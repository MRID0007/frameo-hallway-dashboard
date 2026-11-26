package com.example.hallwayframe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal Home Assistant WebSocket client: over TLS through the house's Cloudflare tunnel (see Net), or over a
 * plain socket for a server on the LAN. Auths with a long-lived token, subscribes to a fixed entity list, keeps
 * a live state map, and exposes call_service. Reconnects forever on drop.
 */
public class HaWs {

    public interface Listener { void onUpdate(); }
    /** times: state-change times (ms, oldest first; the first is the start of the window); null on failure. */
    public interface HistoryCb { void onHistory(long[] times, String[] states); }

    private final String host;
    private final int port;
    private final boolean tls;
    private final String token;
    private final List<String> entityIds;
    private final Listener listener;

    private final Map<String, JSONObject> states = new ConcurrentHashMap<String, JSONObject>();
    private final AtomicInteger msgId = new AtomicInteger(1);
    private final Random rnd = new Random();

    private volatile boolean running = true;
    private volatile boolean connected = false;
    private volatile long lastMsgAt = 0;
    private final Map<Integer, Object[]> pending = new ConcurrentHashMap<Integer, Object[]>();
    private volatile String forecastEntity = null;
    private volatile int hourlyId = -1, dailyId = -1;
    private volatile JSONArray hourly = new JSONArray(), daily = new JSONArray();
    private Socket sock;
    private InputStream in;
    private OutputStream out;

    public HaWs(String host, int port, boolean tls, String token, List<String> ids, Listener l) {
        this.host = host; this.port = port; this.tls = tls; this.token = token;
        this.entityIds = ids; this.listener = l;
    }

    public String state(String eid) {
        JSONObject o = states.get(eid);
        return o == null ? null : o.optString("s", null);
    }

    public JSONObject attrs(String eid) {
        JSONObject o = states.get(eid);
        return o == null ? null : o.optJSONObject("a");
    }

    public double attrNum(String eid, String key, double dflt) {
        JSONObject a = attrs(eid);
        if (a == null) return dflt;
        return a.optDouble(key, dflt);
    }

    public String attrStr(String eid, String key) {
        JSONObject a = attrs(eid);
        return a == null ? null : a.optString(key, null);
    }

    /** Also stream this weather entity's hourly and daily forecasts (call before start()). */
    public void setForecastEntity(String eid) { forecastEntity = eid; }
    public JSONArray hourly() { return hourly; }
    public JSONArray daily() { return daily; }

    public JSONArray attrArr(String eid, String key) {
        JSONObject a = attrs(eid);
        return a == null ? null : a.optJSONArray(key);
    }

    /** True while authenticated and the socket has been heard from recently. */
    public boolean online() { return connected && System.currentTimeMillis() - lastMsgAt < 90000; }

    public void start() {
        new Thread(new Runnable() { public void run() { loop(); } }, "HaWs").start();
    }

    public void stop() {
        running = false;
        try { if (sock != null) sock.close(); } catch (Exception e) {}
    }

    // Home Assistant pings every 55 s (and Cloudflare drops a WebSocket that is silent for 100 s), so this long
    // without a byte means the line has died without saying so: give it up and connect again.
    private static final int QUIET_MS = 125000, DIAL_MS = 12000;
    private String via = "", said = "";                    // how the present connection was made; the last trouble logged
    private int failures = 0;

    private void loop() {
        while (running) {
            String why;
            try { connectAndRun(); why = "the connection was closed"; }
            catch (Exception e) { why = String.valueOf(e); }
            try { if (sock != null) sock.close(); } catch (Exception e) {}
            if (connected) { connected = false; failures = 0; if (listener != null) listener.onUpdate(); }
            else failures++;
            if (running && !why.equals(said)) { said = why; android.util.Log.w("FRAME", "home assistant (" + host + "): " + why + "; trying again"); }
            try { Thread.sleep(Math.min(15000, 3000 * Math.max(1, failures))); } catch (Exception e) {}      // 3 s after a drop, easing to 15 s while it stays down
        }
    }

    private void connectAndRun() throws Exception {
        Socket s;
        if (tls) {
            javax.net.ssl.SSLSocket t = Net.secure(host, port, DIAL_MS);
            via = t.getSession().getProtocol() + " " + t.getSession().getCipherSuite();
            s = t;
        } else { s = Net.dial(host, port, DIAL_MS); via = "plain, on the LAN"; }
        sock = s;
        sock.setTcpNoDelay(true);
        sock.setSoTimeout(QUIET_MS);
        in = new BufferedInputStream(sock.getInputStream());
        out = new BufferedOutputStream(sock.getOutputStream());
        handshake();
        while (running) {
            String msg = readTextMessage();
            if (msg == null) break;
            handle(new JSONObject(msg));
        }
        try { sock.close(); } catch (Exception e) {}
    }

    private void handshake() throws Exception {
        byte[] key = new byte[16];
        rnd.nextBytes(key);
        String b64 = android.util.Base64.encodeToString(key, android.util.Base64.NO_WRAP);
        String req = "GET /api/websocket HTTP/1.1\r\n"
                + "Host: " + host + (port == (tls ? 443 : 80) ? "" : ":" + port) + "\r\n"
                + "User-Agent: frame/1.0\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + b64 + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n";
        out.write(req.getBytes("UTF-8"));
        out.flush();
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            sb.append((char) c);
            int n = sb.length();
            if (n >= 4 && sb.charAt(n - 1) == '\n' && sb.charAt(n - 2) == '\r'
                    && sb.charAt(n - 3) == '\n' && sb.charAt(n - 4) == '\r') break;
        }
        if (sb.indexOf(" 101 ") < 0) {
            int eol = sb.indexOf("\r\n");
            throw new IOException("the WebSocket was refused: " + (eol > 0 ? sb.substring(0, eol) : "no reply"));
        }
    }

    private String readTextMessage() throws Exception {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        while (true) {
            int b0 = in.read();
            if (b0 < 0) return null;
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            int b1 = in.read();
            if (b1 < 0) return null;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;
            if (len == 126) {
                len = ((long) (in.read() & 0xFF) << 8) | (in.read() & 0xFF);
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | (in.read() & 0xFF);
            }
            byte[] mask = null;
            if (masked) { mask = new byte[4]; readFully(mask); }
            byte[] data = new byte[(int) len];
            readFully(data);
            if (masked) for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
            if (opcode == 0x9) { lastMsgAt = System.currentTimeMillis(); writeFrame(0xA, data); continue; }      // ping -> pong (and proof the line is alive)
            if (opcode == 0x8) return null;                         // close
            if (opcode == 0x1 || opcode == 0x0) {
                payload.write(data);
                if (fin) return new String(payload.toByteArray(), "UTF-8");
            }
        }
    }

    private void readFully(byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r < 0) throw new EOFException();
            off += r;
        }
    }

    private synchronized void writeFrame(int opcode, byte[] data) throws IOException {
        out.write(0x80 | opcode);
        int len = data.length;
        if (len < 126) {
            out.write(0x80 | len);
        } else if (len < 65536) {
            out.write(0x80 | 126);
            out.write((len >> 8) & 0xFF);
            out.write(len & 0xFF);
        } else {
            out.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) out.write((int) (((long) len >> (8 * i)) & 0xFF));
        }
        byte[] mask = new byte[4];
        rnd.nextBytes(mask);
        out.write(mask);
        byte[] m = new byte[len];
        for (int i = 0; i < len; i++) m[i] = (byte) (data[i] ^ mask[i & 3]);
        out.write(m);
        out.flush();
    }

    private void sendJson(JSONObject o) throws IOException {
        writeFrame(0x1, o.toString().getBytes("UTF-8"));
    }

    /**
     * Send a command with the next message id. Allocating the id and writing the frame happen under one
     * lock, because Home Assistant rejects ids that arrive out of order (several threads send at once).
     * `waiter`, if given, is registered for the reply before the frame goes out.
     */
    private int sendCmd(JSONObject o, Object[] waiter) throws Exception {
        synchronized (msgId) {
            int id = msgId.getAndIncrement();
            o.put("id", id);
            if (waiter != null) pending.put(id, waiter);
            try { sendJson(o); } catch (IOException e) { pending.remove(id); throw e; }
            return id;
        }
    }

    private void handle(JSONObject m) throws Exception {
        String type = m.optString("type");
        lastMsgAt = System.currentTimeMillis();
        if ("auth_required".equals(type)) {
            sendJson(new JSONObject().put("type", "auth").put("access_token", token));
        } else if ("auth_ok".equals(type)) {
            connected = true; said = "";
            android.util.Log.i("FRAME", "home assistant: connected to " + host + " (" + via + ")");
            JSONObject sub = new JSONObject().put("type", "subscribe_entities");
            sub.put("entity_ids", new JSONArray(entityIds));
            sendCmd(sub, null);
            if (forecastEntity != null) {
                synchronized (msgId) {                               // ids must be known before the first event arrives
                    hourlyId = msgId.get(); dailyId = hourlyId + 1;
                    sendCmd(new JSONObject().put("type", "weather/subscribe_forecast")
                            .put("forecast_type", "hourly").put("entity_id", forecastEntity), null);
                    sendCmd(new JSONObject().put("type", "weather/subscribe_forecast")
                            .put("forecast_type", "daily").put("entity_id", forecastEntity), null);
                }
            }
        } else if ("auth_invalid".equals(type)) {
            throw new IOException("auth invalid");
        } else if ("result".equals(type)) {
            Object[] req = pending.remove(m.optInt("id", -2));
            if (req == null) return;
            HistoryCb cb = (HistoryCb) req[1];
            JSONObject res = m.optJSONObject("result");
            JSONArray arr = res == null ? null : res.optJSONArray((String) req[0]);
            if (!m.optBoolean("success", false) || arr == null || arr.length() == 0) { cb.onHistory(null, null); return; }
            long[] t = new long[arr.length()]; String[] st = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o.has("mean")) {                                   // statistics row: {start, end, mean}
                    st[i] = o.isNull("mean") ? "" : String.valueOf(o.optDouble("mean"));
                    Object s0 = o.opt("start");
                    t[i] = s0 instanceof Number ? ((Number) s0).longValue() : isoMs(String.valueOf(s0));
                    continue;
                }
                st[i] = o.optString("s", o.optString("state", ""));
                t[i] = Math.max((Long) req[2], (long) (o.optDouble("lc", o.optDouble("lu", 0)) * 1000.0));
            }
            cb.onHistory(t, st);
        } else if ("event".equals(type)) {
            JSONObject ev = m.optJSONObject("event");
            if (ev == null) return;
            int id = m.optInt("id", -2);
            if (id == hourlyId || id == dailyId) {
                JSONArray f = ev.optJSONArray("forecast");
                if (f != null) { if (id == hourlyId) hourly = f; else daily = f; }
                if (listener != null) listener.onUpdate();
                return;
            }
            boolean changed = false;
            JSONObject a = ev.optJSONObject("a");
            if (a != null) {
                for (Iterator<String> it = a.keys(); it.hasNext(); ) {
                    String eid = it.next();
                    JSONObject e = a.optJSONObject(eid);
                    JSONObject st = new JSONObject();
                    st.put("s", e.optString("s"));
                    st.put("a", e.optJSONObject("a") == null ? new JSONObject() : e.optJSONObject("a"));
                    states.put(eid, st);
                }
                changed = true;
            }
            JSONObject c = ev.optJSONObject("c");
            if (c != null) {
                for (Iterator<String> it = c.keys(); it.hasNext(); ) {
                    String eid = it.next();
                    JSONObject ch = c.optJSONObject(eid);
                    JSONObject plus = ch.optJSONObject("+");
                    JSONObject cur = states.get(eid);
                    if (cur == null) { cur = new JSONObject(); cur.put("a", new JSONObject()); states.put(eid, cur); }
                    if (plus != null) {
                        if (plus.has("s")) cur.put("s", plus.optString("s"));
                        JSONObject pa = plus.optJSONObject("a");
                        if (pa != null) {
                            JSONObject curA = cur.optJSONObject("a");
                            if (curA == null) { curA = new JSONObject(); cur.put("a", curA); }
                            for (Iterator<String> ai = pa.keys(); ai.hasNext(); ) {
                                String k = ai.next();
                                curA.put(k, pa.get(k));
                            }
                        }
                    }
                }
                changed = true;
            }
            if (changed && listener != null) listener.onUpdate();
        }
    }

    /**
     * Ask for an entity's 5-minute mean statistics since startMs (288 points a day, however chatty the
     * sensor is). Calls back with null if the entity has no statistics. Runs on the socket thread.
     */
    public void stats(final String entityId, final long startMs, final HistoryCb cb) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", java.util.Locale.US);
                    f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    sendCmd(new JSONObject().put("type", "recorder/statistics_during_period")
                            .put("start_time", f.format(new java.util.Date(startMs)))
                            .put("statistic_ids", new JSONArray().put(entityId))
                            .put("period", "5minute").put("types", new JSONArray().put("mean")),
                            new Object[]{entityId, cb, startMs});
                } catch (Exception e) { cb.onHistory(null, null); }
            }
        }).start();
    }

    private static long isoMs(String iso) {
        try {
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            in.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return in.parse(iso.substring(0, 19)).getTime();
        } catch (Exception e) { return 0; }
    }

    /** Ask the recorder for an entity's state changes since startMs. The callback runs on the socket thread. */
    public void history(final String entityId, final long startMs, final HistoryCb cb) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", java.util.Locale.US);
                    f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    sendCmd(new JSONObject().put("type", "history/history_during_period")
                            .put("start_time", f.format(new java.util.Date(startMs)))
                            .put("entity_ids", new JSONArray().put(entityId))
                            .put("minimal_response", true).put("no_attributes", true)
                            .put("include_start_time_state", true).put("significant_changes_only", false),
                            new Object[]{entityId, cb, startMs});
                } catch (Exception e) { cb.onHistory(null, null); }
            }
        }).start();
    }

    /**
     * Blocking GET against Home Assistant's REST API (call it off the UI thread). Returns the body, "" if the
     * endpoint does not exist (404 — e.g. no calendar integration is loaded), or null if HA could not be reached.
     */
    public String httpGet(String pathAndQuery) {
        java.net.HttpURLConnection c = null;
        try {
            c = Net.open((tls ? "https://" : "http://") + host + (port == (tls ? 443 : 80) ? "" : ":" + port) + pathAndQuery);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setConnectTimeout(10000); c.setReadTimeout(20000);
            int code = c.getResponseCode();
            if (code == 404) return "";
            if (code != 200) return null;
            InputStream is = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) { return null; }
        finally { if (c != null) c.disconnect(); }
    }

    /**
     * Blocking POST of a JSON body to Home Assistant's REST API (off the UI thread). Returns the response body, or
     * null if it failed. Not held back in rehearsal: it is only used for things that change nothing in the house
     * (asking for a spoken message, which Home Assistant just renders).
     */
    public String httpPost(String path, JSONObject body) {
        java.net.HttpURLConnection c = null;
        try {
            c = Net.open((tls ? "https://" : "http://") + host + (port == (tls ? 443 : 80) ? "" : ":" + port) + path);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Content-Type", "application/json");
            c.setConnectTimeout(10000); c.setReadTimeout(60000);
            java.io.OutputStream os = c.getOutputStream(); os.write(body.toString().getBytes("UTF-8")); os.close();
            if (c.getResponseCode() != 200) return null;
            return new String(readAll(c.getInputStream()), "UTF-8");
        } catch (Exception e) { return null; }
        finally { if (c != null) c.disconnect(); }
    }

    /** Blocking GET of a file Home Assistant serves (e.g. /api/tts_proxy/...), as bytes; null if it failed. */
    public byte[] httpBytes(String path) {
        java.net.HttpURLConnection c = null;
        try {
            c = Net.open((tls ? "https://" : "http://") + host + (port == (tls ? 443 : 80) ? "" : ":" + port) + path);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setConnectTimeout(10000); c.setReadTimeout(60000);
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Exception e) { return null; }
        finally { if (c != null) c.disconnect(); }
    }

    private static byte[] readAll(InputStream is) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        return bo.toByteArray();
    }

    /** One service call addressed to several entities, so they act together. */
    public void callService(final String domain, final String service, final String[] entityIds, final JSONObject data) {
        new Thread(new Runnable() {
            public void run() {
                if (dry) { rehearse(domain, service, entityIds, data); return; }
                try {
                    JSONArray ids = new JSONArray();
                    for (String e : entityIds) ids.put(e);
                    JSONObject o = new JSONObject()
                            .put("type", "call_service")
                            .put("domain", domain).put("service", service)
                            .put("target", new JSONObject().put("entity_id", ids));
                    if (data != null) o.put("service_data", data);
                    sendCmd(o, null);
                } catch (Exception e) {}
            }
        }).start();
    }

    public void callService(String domain, String service, String entityId) {
        callService(domain, service, new String[]{entityId}, null);
    }

    public void callService(String domain, String service, String entityId, JSONObject data) {
        callService(domain, service, new String[]{entityId}, data);
    }

    // ---------- rehearsal mode ----------

    private volatile boolean dry = false;

    /**
     * Rehearsal mode (`adb shell setprop debug.frame.dry 1`): service calls are logged and acted out on the local
     * state map instead of being sent, so every control can be exercised without touching the real house.
     * Leaving it reconnects, so a fresh snapshot from Home Assistant replaces whatever was acted out.
     */
    public void setDry(boolean d) {
        if (d == dry) return;
        dry = d;
        android.util.Log.i("FRAME", "rehearsal mode " + (d ? "ON: nothing is sent to Home Assistant" : "off"));
        if (!d) { try { if (sock != null) sock.close(); } catch (Exception e) {} }
    }

    public boolean dry() { return dry; }

    /** Rehearsal only: pretend an entity is in this state (e.g. the hallway sensor seeing movement), on the local copy. */
    public void pretend(String entityId, String state) {
        if (!dry) return;
        JSONObject cur = states.get(entityId);
        try {
            if (cur == null) { cur = new JSONObject(); cur.put("a", new JSONObject()); states.put(entityId, cur); }
            if (state.equals(cur.optString("s"))) return;
            cur.put("s", state);
        } catch (Exception e) { return; }
        android.util.Log.i("FRAME", "DRY pretend " + entityId + " = " + state);
        if (listener != null) listener.onUpdate();
    }

    private void rehearse(String domain, String service, String[] ids, JSONObject data) {
        android.util.Log.i("FRAME", "DRY " + domain + "." + service + " " + java.util.Arrays.toString(ids) + (data == null ? "" : " " + data));
        try { Thread.sleep(280); } catch (Exception e) {}             // about what the real round trip takes
        try {
            for (String id : ids) {
                JSONObject cur = states.get(id);
                if (cur == null) continue;
                JSONObject a = cur.optJSONObject("a");
                if (a == null) { a = new JSONObject(); cur.put("a", a); }
                if ("light".equals(domain)) {
                    boolean on = !"turn_off".equals(service);
                    cur.put("s", on ? "on" : "off");
                    if (on && data != null) {
                        if (data.has("brightness_pct")) a.put("brightness", Math.round(data.optDouble("brightness_pct") * 2.55));
                        if (data.has("rgb_color")) { a.put("rgb_color", data.get("rgb_color")); a.put("color_mode", "rgb"); }
                        if (data.has("color_temp_kelvin")) {
                            int k = data.optInt("color_temp_kelvin"), c = Skin.kelvin(k);
                            a.put("color_temp_kelvin", k); a.put("color_mode", "color_temp");
                            a.put("rgb_color", new JSONArray().put((c >> 16) & 0xFF).put((c >> 8) & 0xFF).put(c & 0xFF));
                        }
                    }
                    if (on && a.isNull("brightness")) a.put("brightness", 255);
                } else if ("climate".equals(domain) && data != null) {
                    if ("set_hvac_mode".equals(service)) cur.put("s", data.optString("hvac_mode", "off"));
                    if ("set_temperature".equals(service)) a.put("temperature", data.optDouble("temperature"));
                }
            }
        } catch (Exception e) {}
        if (listener != null) listener.onUpdate();
    }
}
