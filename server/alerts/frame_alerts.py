#!/usr/bin/env python3
"""
Warnings that matter at home, for the hallway frame.

Runs on the home server once a minute (cron). Reads the official warning feeds, keeps only what applies to the
house, and publishes the result to Home Assistant as one sensor, `sensor.home_alerts`, which the frame follows
over its WebSocket and which automations can use too.

Sources (each polled on its own schedule; a failing source never clears the others):
  - Bureau of Meteorology warnings, anonymous FTP (ftp.bom.gov.au/anon/gen/fwo, documented on the Bureau's data
    feeds page): severe weather, severe thunderstorms, heatwave, fire weather and the rest, by forecast district.
  - VicEmergency's public map feed (emergency.vic.gov.au/public/events-geojson.json; not a documented API, used
    with the owner's agreement): warnings with their areas drawn, so floods, fires and smoke count only when the
    house is inside an area (or near one, shown but not announced).
  - CFA's RSS for the fire district: the fire danger rating and total fire ban, today and the next days.
  - EPA Victoria AirWatch (needs a free API key in ~/frame-alerts/epa_key): PM2.5 at the nearest monitoring site.

Outside Victoria: set "bom_prefix" to the Bureau's product prefix for your state (IDV Victoria, IDN New South Wales
and the ACT, IDQ Queensland, IDS South Australia, IDW Western Australia, IDT Tasmania, IDD Northern Territory) and
"district" to your forecast district's name as the Bureau writes it, and switch off the Victorian sources in
"sources" (VicEmergency, CFA and EPA Victoria cover Victoria only). All four are on when "sources" is left out.

Levels follow the Australian Warning System: 1 Advice (yellow), 2 Watch and Act (orange), 3 Emergency Warning
(red). The sensor's state is the highest level present: none, advice, watch_and_act or emergency.

    frame_alerts.py            fetch what is due and publish if anything changed
    frame_alerts.py --dry      fetch everything now and print the sensor instead of publishing it
"""
import sys, os, json, time, math, re, html, ftplib, io, urllib.request, fcntl
import xml.etree.ElementTree as ET
from datetime import datetime, timezone, timedelta

HOME = os.path.expanduser('~/frame-alerts')
CFG = json.load(open(os.path.join(HOME, 'config.json')))
STATE = os.path.join(HOME, 'state.json')
LOG = os.path.join(HOME, 'alerts.log')
HA = CFG.get('ha', 'http://127.0.0.1:8123')
ENTITY = CFG.get('entity', 'sensor.home_alerts')
UA = 'home-alerts/1.0 (hallway frame; polls once a minute)'
DRY = '--dry' in sys.argv

LAT, LON = CFG['lat'], CFG['lon']
BOM_PREFIX = CFG.get('bom_prefix', 'IDV')                # the Bureau's state products: IDV Vic, IDN NSW + ACT, IDQ, IDS, IDW, IDT, IDD
DISTRICT = CFG.get('district', 'Central')                # Bureau public / fire weather district
FIRE_DISTRICT = CFG.get('fire_district', 'central')      # CFA feed name (the file name in the CFA's RSS address)
FIRE_DISTRICT_NAME = CFG.get('fire_district_name', DISTRICT)   # the district as the CFA feed's text names it
SOURCES = {'bom': True, 'vicemergency': True, 'cfa': True, 'epa': True}
SOURCES.update({k: bool(v) for k, v in (CFG.get('sources') or {}).items() if k in SOURCES})
PLACES = [p.lower() for p in CFG.get('places', ['Melbourne'])]   # a warning naming one of these is for us
NEAR_KM = CFG.get('near_km', 5.0)

EVERY = {'bom': 180, 'vic': 60, 'cfa': 1800, 'epa': 900}


def log(*a):
    line = datetime.now().strftime('%Y-%m-%d %H:%M:%S ') + ' '.join(str(x) for x in a)
    if DRY: print(line, file=sys.stderr)
    try:
        if os.path.exists(LOG) and os.path.getsize(LOG) > 2_000_000: os.replace(LOG, LOG + '.1')
        with open(LOG, 'a') as f: f.write(line + '\n')
    except OSError: pass


def get(url, headers=None, timeout=30):
    h = {'User-Agent': UA, 'Accept-Encoding': 'gzip'}
    h.update(headers or {})
    r = urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=timeout)
    b = r.read()
    if r.headers.get('Content-Encoding') == 'gzip' or b[:2] == b'\x1f\x8b':
        import gzip; b = gzip.decompress(b)
    return b


def ms(dt): return int(dt.timestamp() * 1000)


def parse_time(s):
    if not s: return None
    try: return datetime.fromisoformat(s.replace('Z', '+00:00'))
    except ValueError: return None


# ------------------------------------------------------------------ geometry (VicEmergency areas)

def km(lat1, lon1, lat2, lon2):
    p = math.pi / 180
    a = 0.5 - math.cos((lat2 - lat1) * p) / 2 + math.cos(lat1 * p) * math.cos(lat2 * p) * (1 - math.cos((lon2 - lon1) * p)) / 2
    return 12742 * math.asin(math.sqrt(max(0.0, a)))


def in_ring(lon, lat, ring):
    inside = False
    j = len(ring) - 1
    for i in range(len(ring)):
        xi, yi = ring[i][0], ring[i][1]; xj, yj = ring[j][0], ring[j][1]
        if (yi > lat) != (yj > lat) and lon < (xj - xi) * (lat - yi) / ((yj - yi) or 1e-12) + xi: inside = not inside
        j = i
    return inside


def polygons(g):
    if not g: return
    t = g.get('type')
    if t == 'Polygon': yield g['coordinates']
    elif t == 'MultiPolygon':
        for p in g['coordinates']: yield p
    elif t == 'GeometryCollection':
        for gg in g.get('geometries', []): yield from polygons(gg)


def points(g):
    if not g: return
    t = g.get('type')
    if t == 'Point': yield g['coordinates']
    elif t == 'GeometryCollection':
        for gg in g.get('geometries', []): yield from points(gg)
    elif t in ('Polygon', 'MultiPolygon'):
        for p in polygons(g):
            for c in p[0][::max(1, len(p[0]) // 200)]: yield c


def where_is_home(g):
    """'in' if the house is inside one of the feature's areas, 'near' if within NEAR_KM of it, else None."""
    for p in polygons(g):
        if p and in_ring(LON, LAT, p[0]) and not any(in_ring(LON, LAT, h) for h in p[1:]): return 'in'
    d = min((km(LAT, LON, c[1], c[0]) for c in points(g)), default=1e9)
    return 'near' if d <= NEAR_KM else None


# ------------------------------------------------------------------ wording

KIND_WORDS = [  # (kind, words in the event or headline)
    ('fire', ('bushfire', 'grass fire', 'grassfire', 'scrub fire', 'fire weather', 'fire danger', 'total fire ban', 'fire')),
    ('smoke', ('smoke', 'air quality')),
    ('flood', ('flood', 'riverine', 'flash flood', 'dam ')),
    ('storm', ('thunderstorm', 'storm')),
    ('heat', ('heatwave', 'heat')),
    ('wind', ('wind',)),
    ('rain', ('rain',)),
    ('asthma', ('thunderstorm asthma', 'asthma')),
    ('frost', ('frost',)),
    ('coast', ('surf', 'coastal', 'tide')),
]


def kind_of(*texts):
    t = ' '.join(x for x in texts if x).lower()
    if 'asthma' in t: return 'asthma'
    for k, ws in KIND_WORDS:
        if any(w in t for w in ws): return k
    return 'other'


def sentence_case(s):
    s = re.sub(r'\s+', ' ', s or '').strip()
    return s[:1].upper() + s[1:].lower() if s.isupper() else s


def when_words(dt):
    """'until 5 am Saturday' style, in local time."""
    if not dt: return ''
    lt = dt.astimezone()
    now = datetime.now().astimezone()
    h = lt.strftime('%I').lstrip('0') + (':' + lt.strftime('%M') if lt.minute else '') + ' ' + lt.strftime('%p').lower().replace('am', 'a.m.').replace('pm', 'p.m.')
    day = '' if lt.date() == now.date() else ' tomorrow' if lt.date() == (now + timedelta(days=1)).date() else ' ' + lt.strftime('%A')
    return h + day


LEVEL_WORD = {1: 'advice', 2: 'watch_and_act', 3: 'emergency'}
LEVEL_SAY = {1: 'Advice.', 2: 'Watch and act.', 3: 'Emergency warning.'}


# ------------------------------------------------------------------ Bureau of Meteorology

def bom():
    out = []
    ftp = ftplib.FTP('ftp.bom.gov.au', timeout=30)
    ftp.login()
    ftp.cwd('/anon/gen/fwo')
    names = [n for n in ftp.nlst() if re.fullmatch(re.escape(BOM_PREFIX) + r'\d{5}\.amoc\.xml', n)]
    def fetch(n):
        b = io.BytesIO(); ftp.retrbinary('RETR ' + n, b.write); return b.getvalue()
    now = datetime.now(timezone.utc)
    for n in names:
        try: root = ET.fromstring(fetch(n))
        except Exception as e: log('bom', n, 'unreadable', e); continue
        pid = root.findtext('identifier') or n[:8]
        issued = parse_time(root.findtext('issue-time-utc'))
        txt = None
        for hz in root.iter('hazard'):
            phase = hz.get('phase', '')
            if phase == 'CAN' or hz.get('severity') == 'CAN': continue
            end = parse_time(hz.get('end-time-utc')) or parse_time(root.findtext('expiry-time'))
            if end and end < now: continue
            areas = [(a.get('aac', ''), a.get('description', ''), a.get('type', '')) for a in hz.iter('area')]
            if any(t in ('coast', 'marine', 'high-seas', 'local-waters') for _, _, t in areas): continue
            ours = [a for a in areas if a[1] == DISTRICT and a[2] in ('public-district', 'fire-district', 'fire-weather-district')]
            headline = (hz.findtext('headline') or '').strip()
            if not ours and not any(p in headline.lower() for p in PLACES): continue
            low = headline.lower()
            if any(w in low for w in ('sheep graziers', 'road weather', 'bushwalkers')): continue
            if txt is None:
                try: txt = fetch(pid + '.txt').decode('utf-8', 'replace')
                except Exception: txt = ''
            # "For people in X, Y and parts of Central ..." / "Locations which may be affected include A, B ..."
            people = re.search(r'For people in (.*?)(?:\.\s*$|\n\n)', txt, re.S | re.M)
            people = re.sub(r'\s+', ' ', people.group(1)) if people else ''
            places = re.search(r'Locations which may be affected include (.*?)\.\s', txt, re.S)
            places = re.sub(r'\s+', ' ', places.group(1)) if places else ''
            parts = bool(re.search(r'parts of [^.]*\b' + re.escape(DISTRICT) + r'\b', people))
            named = any(p in places.lower() for p in PLACES)
            full = (ours and not parts) or named
            # how serious
            if 'very dangerous' in low or 'extreme heatwave' in low or 'catastrophic' in low: level = 3
            elif any(w in low for w in ('severe weather', 'severe thunderstorm', 'severe heatwave', 'fire weather warning', 'flood warning')): level = 2
            else: level = 1
            if not full: level = 1                           # for somewhere else in the district: shown, not announced
            what = re.sub(r'^.*?(warning|watch)\s+(for\s+)?', '', headline, count=1, flags=re.I)
            what = re.sub(r'\s+for\s+(the\s+)?[A-Z][^.]*?(forecast districts?|districts?)\b.*$', '', what).strip()
            title = re.match(r'^(.*?warning|.*?watch)', headline, re.I)
            title = (title.group(1) if title else headline).upper()
            advice = [re.sub(r'\s+', ' ', a).strip() for a in re.findall(r'^\s*\*\s*(.+)$', txt, re.M)][:5]
            where = 'Your area' if named else ('Parts of the ' + DISTRICT + ' district' if parts else 'The ' + DISTRICT + ' district')
            if places: where += ' (' + places + ')' if not named else ''
            speak = ' '.join(x for x in (LEVEL_SAY[level] if level > 1 else '', title.capitalize() + '.', (what[:1].upper() + what[1:].lower() + '.') if what else '',
                                         ('For ' + where.split(' (')[0].lower() + '.') if where else '', ('Until ' + when_words(end) + '.') if end else '') if x)
            out.append(dict(id='bom:%s:%s' % (pid, hz.get('index', '1')), src='Bureau of Meteorology', level=level,
                            kind=kind_of(headline), title=title, what=what[:1].upper() + what[1:].lower(), where=where,
                            issued=ms(issued) if issued else 0, until=ms(end) if end else 0, advice=advice, speak=speak,
                            near=not full))
    ftp.quit()
    return out


# ------------------------------------------------------------------ VicEmergency

VIC_LEVEL = {'emergency warning': 3, 'evacuate now': 3, 'watch and act': 2, 'prepare to evacuate': 2, 'advice': 1,
             'community update': 1, 'community information': 1}


def vic():
    j = json.loads(get('https://emergency.vic.gov.au/public/events-geojson.json', {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) ' + UA}))
    out = []
    for f in j.get('features', []):
        p = f.get('properties') or {}
        if p.get('feedType') != 'warning': continue
        at = where_is_home(f.get('geometry'))
        if not at: continue
        cap = p.get('cap') if isinstance(p.get('cap'), dict) else {}
        c1 = (p.get('category1') or '').strip()
        level = VIC_LEVEL.get(c1.lower(), 1)
        event = cap.get('event') or p.get('category2') or c1
        if at == 'near': level = 1
        text = p.get('text') or ''
        lines = [l.strip() for l in text.splitlines() if l.strip()]
        advice = [re.sub(r'^[-*•]\s*', '', l) for l in lines if re.match(r'^[-*•]\s', l)][:5]
        where = ('Your area' if at == 'in' else 'Near you') + (' (' + p.get('location') + ')' if p.get('location') else '')
        title = event.upper()
        upd = parse_time(p.get('updated') or p.get('created'))
        speak = ' '.join(x for x in (LEVEL_SAY[level] if level > 1 else '', event[:1].upper() + event[1:].lower() + '.', 'For your area.' if at == 'in' else 'Near you.',
                                     (p.get('action') + '.') if p.get('action') and p.get('action') not in ('Stay Informed',) else '') if x)
        out.append(dict(id='vic:%s' % (p.get('id') or p.get('sourceId')), src=(cap.get('senderName') or p.get('sourceOrg') or 'VicEmergency'),
                        level=level, kind=kind_of(event, p.get('category2'), c1), title=title,
                        what=(advice[0] if advice else (p.get('action') or '')), where=where, issued=ms(upd) if upd else 0, until=0,
                        advice=advice[1:], speak=speak, near=at == 'near'))
    return out


# ------------------------------------------------------------------ CFA fire danger and total fire bans

RATING_LEVEL = {'HIGH': 1, 'EXTREME': 2, 'CATASTROPHIC': 3}


def cfa():
    root = ET.fromstring(get('https://www.cfa.vic.gov.au/cfa/rssfeed/%s-firedistrict_rss.xml' % FIRE_DISTRICT))
    days = []
    for it in root.iter('item'):
        title = it.findtext('title') or ''
        desc = html.unescape(re.sub(r'<[^>]+>', ' ', it.findtext('description') or ''))
        m = re.search(re.escape(FIRE_DISTRICT_NAME) + r':\s*([A-Z ]+?)\s{2,}|' + re.escape(FIRE_DISTRICT_NAME) + r':\s*([A-Z]+(?: [A-Z]+)?)', desc)
        if not re.match(r'^[A-Z][a-z]+day, \d', title): continue
        rating = (m.group(1) or m.group(2)).strip() if m else ''
        tfb = bool(re.search(r'\bis (?:currently )?a day of Total Fire Ban', desc)) and 'not currently a day of Total Fire Ban' not in desc
        try: d = datetime.strptime(title, '%A, %d %B %Y').date()
        except ValueError: continue
        days.append(dict(date=d.isoformat(), rating=rating if rating and rating != 'NO RATING' else '', tfb=tfb))
    today = datetime.now().date()
    out = []
    for i, d in enumerate(days):
        dd = datetime.fromisoformat(d['date']).date()
        if dd < today or dd > today + timedelta(days=1): continue
        lvl = RATING_LEVEL.get(d['rating'], 0)
        tomorrow = dd != today
        label = 'today' if not tomorrow else 'tomorrow'
        if d['tfb']:
            out.append(dict(id='cfa:tfb:' + d['date'], src='CFA', level=1 if tomorrow else max(2, lvl), kind='fire', title='TOTAL FIRE BAN',
                            what='Total fire ban ' + label + ('' if not d['rating'] else ', fire danger ' + d['rating'].lower()),
                            where='The ' + FIRE_DISTRICT_NAME + ' fire district', issued=0, until=0,
                            advice=['No fires may be lit or kept alight in the open', 'Check what you can and cannot do at cfa.vic.gov.au'],
                            speak=('Watch and act. ' if not tomorrow else '') + 'Total fire ban ' + label + ' for the ' + FIRE_DISTRICT_NAME + ' fire district.', near=False))
        elif lvl:
            out.append(dict(id='cfa:fdr:%s:%s' % (d['date'], d['rating']), src='CFA', level=1 if tomorrow else lvl, kind='fire',
                            title=d['rating'] + ' FIRE DANGER', what='Fire danger rating ' + d['rating'].lower() + ' ' + label,
                            where='The ' + FIRE_DISTRICT_NAME + ' fire district', issued=0, until=0, advice=[],
                            speak=('' if tomorrow or lvl < 2 else LEVEL_SAY[lvl] + ' ') + sentence_case(d['rating']) + ' fire danger ' + label + '.', near=False))
    return out, days[:4]


# ------------------------------------------------------------------ EPA AirWatch

EPA_BASE = 'https://gateway.api.epa.vic.gov.au/environmentMonitoring/v1/sites/'
AIR_LEVEL = {'poor': 1, 'very poor': 2, 'extremely poor': 2}


def epa(state):
    kp = os.path.join(HOME, 'epa_key')
    if not os.path.exists(kp): return [], {'status': 'no key'}
    key = open(kp).read().strip()
    h = {'X-API-Key': key, 'Accept': 'application/json'}
    site = state.get('epa_site')
    if not site or time.time() - state.get('epa_site_at', 0) > 7 * 86400:
        j = json.loads(get(EPA_BASE + '?environmentalSegment=air&location=[%f,%f]' % (LAT, LON), h))
        recs = [r for r in j.get('records', []) if r.get('siteHealthAdvices')]
        if not recs: return [], None
        site = {'id': recs[0]['siteID'], 'name': recs[0].get('siteName', '')}
        state['epa_site'], state['epa_site_at'] = site, time.time()
    j = json.loads(get(EPA_BASE + site['id'] + '/parameters', h))
    air = None
    for prm in j.get('parameters', []):
        if prm.get('name') not in ('PM2.5', 'Particles'): continue
        for ts in prm.get('timeSeriesReadings', []):
            if ts.get('timeSeriesName') != '1HR_AV' or not ts.get('readings'): continue
            r = ts['readings'][0]
            air = dict(site=site['name'], pm25=r.get('averageValue'), advice=r.get('healthAdvice') or '', at=r.get('until') or '')
    out = []
    if air and AIR_LEVEL.get(str(air['advice']).lower()):
        lvl = AIR_LEVEL[str(air['advice']).lower()]
        out.append(dict(id='epa:' + str(air['advice']).lower(), src='EPA Victoria', level=lvl, kind='smoke', title='AIR QUALITY ' + str(air['advice']).upper(),
                        what='Fine particles (PM2.5) %s µg/m³' % (round(air['pm25']) if isinstance(air['pm25'], (int, float)) else air['pm25']),
                        where='Nearest monitor: ' + site['name'], issued=0, until=0,
                        advice=['Keep windows and doors closed', 'Limit time and exercise outdoors', 'People with heart or lung conditions should follow their health plan'],
                        speak=(LEVEL_SAY[lvl] + ' ' if lvl > 1 else '') + 'Air quality is ' + str(air['advice']).lower() + ', from smoke or dust.', near=False))
    return out, air


# ------------------------------------------------------------------ publishing

def ha(method, path, body=None):
    tok = open(os.path.expanduser('~/.ha_token')).read().strip()
    r = urllib.request.Request(HA + path, method=method, data=json.dumps(body).encode() if body is not None else None,
                               headers={'Authorization': 'Bearer ' + tok, 'Content-Type': 'application/json'})
    return json.load(urllib.request.urlopen(r, timeout=20))


def main():
    os.makedirs(HOME, exist_ok=True)
    lock = open(os.path.join(HOME, '.lock'), 'w')
    try: fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError: return                                     # the last run is still going
    try: state = json.load(open(STATE))
    except Exception: state = {}
    now = time.time()
    got = state.setdefault('got', {})
    for src, fn in (('bom', bom), ('vic', vic), ('cfa', cfa), ('epa', lambda: epa(state))):
        if not SOURCES['vicemergency' if src == 'vic' else src]:      # switched off in config.json: forget what it said
            got.pop(src, None); state.setdefault('ok', {}).pop(src, None)
            if src == 'cfa': state.pop('fire', None)
            if src == 'epa': state.pop('air', None)
            continue
        last = state.setdefault('at', {}).get(src, 0)
        if not DRY and now - last < EVERY[src]: continue
        try:
            res = fn()
            if src == 'cfa': got['cfa'], state['fire'] = res
            elif src == 'epa': got['epa'], state['air'] = res
            else: got[src] = res
            state['at'][src] = now
            state.setdefault('ok', {})[src] = True
        except Exception as e:
            state.setdefault('ok', {})[src] = False
            state['at'][src] = now - EVERY[src] + 60               # try again in a minute
            log(src, 'failed:', repr(e)[:200])
    alerts = [a for s in ('vic', 'bom', 'cfa', 'epa') for a in got.get(s, [])]
    nowms = int(now * 1000)
    alerts = [a for a in alerts if not a.get('until') or a['until'] > nowms]
    alerts.sort(key=lambda a: (-a['level'], a.get('near', False), -a.get('issued', 0)))
    top = max((a['level'] for a in alerts if not a.get('near')), default=0)
    attrs = dict(friendly_name='Home alerts', icon='mdi:alert-outline', alerts=alerts[:8], fire=state.get('fire') or [],
                 air=state.get('air'), sources={k: ('ok' if v else 'failing') for k, v in state.get('ok', {}).items()},
                 checked=datetime.now().astimezone().replace(second=0, microsecond=0, minute=datetime.now().minute // 10 * 10).isoformat())
    body = dict(state=LEVEL_WORD.get(top, 'none'), attributes=attrs)
    sig = json.dumps(body, sort_keys=True)
    if DRY:
        print(json.dumps(body, indent=1, ensure_ascii=False))
    elif sig != state.get('sig') or now - state.get('pub', 0) > 600:
        try:
            ha('POST', '/api/states/' + ENTITY, body)
            state['sig'], state['pub'] = sig, now
            if body['state'] != state.get('last_state'):
                log('state', state.get('last_state'), '->', body['state'], [a['title'] for a in alerts])
                state['last_state'] = body['state']
        except Exception as e:
            log('publish failed:', repr(e)[:200])
    tmp = STATE + '.tmp'
    json.dump(state, open(tmp, 'w'), default=str)
    os.replace(tmp, STATE)


if __name__ == '__main__':
    main()
