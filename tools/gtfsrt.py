"""Minimal GTFS-Realtime (protobuf) trip-update decoder, no dependencies."""
import sys, collections, time


def varint(b, i):
    r = 0; s = 0
    while True:
        c = b[i]; i += 1
        r |= (c & 0x7F) << s
        if c < 0x80:
            return r, i
        s += 7


def fields(b, i=0, end=None):
    """Yield (field_number, wire_type, value) for one message."""
    end = len(b) if end is None else end
    while i < end:
        key, i = varint(b, i)
        f, wt = key >> 3, key & 7
        if wt == 0:
            v, i = varint(b, i)
        elif wt == 2:
            ln, i = varint(b, i)
            v = (i, i + ln); i += ln
        elif wt == 5:
            v = b[i:i + 4]; i += 4
        elif wt == 1:
            v = b[i:i + 8]; i += 8
        else:
            raise ValueError("wire type %d" % wt)
        yield f, wt, v


def sint(v, bits=64):
    return v - (1 << bits) if v >= (1 << (bits - 1)) else v


def parse(b):
    """Return list of trips: dict(trip_id, route_id, direction_id, start_time, rel, stops=[...])."""
    out = []
    for f, wt, v in fields(b):
        if f != 2:
            continue
        ent = {}
        for f2, wt2, v2 in fields(b, *v):
            if f2 != 3:
                continue
            tu = {"stops": [], "rel": 0}
            for f3, wt3, v3 in fields(b, *v2):
                if f3 == 1:
                    for f4, wt4, v4 in fields(b, *v3):
                        if f4 == 1: tu["trip_id"] = b[v4[0]:v4[1]].decode()
                        elif f4 == 2: tu["start_time"] = b[v4[0]:v4[1]].decode()
                        elif f4 == 3: tu["start_date"] = b[v4[0]:v4[1]].decode()
                        elif f4 == 4: tu["rel"] = v4
                        elif f4 == 5: tu["route_id"] = b[v4[0]:v4[1]].decode()
                        elif f4 == 6: tu["direction_id"] = v4
                elif f3 == 2:
                    st = {"rel": 0}
                    for f4, wt4, v4 in fields(b, *v3):
                        if f4 == 1: st["seq"] = v4
                        elif f4 == 4: st["stop_id"] = b[v4[0]:v4[1]].decode()
                        elif f4 == 5: st["rel"] = v4
                        elif f4 in (2, 3):
                            ev = {}
                            for f5, wt5, v5 in fields(b, *v4):
                                if f5 == 1: ev["delay"] = sint(v5, 64) if v5 > (1 << 62) else v5
                                elif f5 == 2: ev["time"] = v5
                            st["arr" if f4 == 2 else "dep"] = ev
                    tu["stops"].append(st)
            ent = tu
        if ent:
            out.append(ent)
    return out


if __name__ == "__main__":
    b = open(sys.argv[1], "rb").read()
    trips = parse(b)
    print("trips:", len(trips), "bytes:", len(b))
    routes = collections.Counter(t.get("route_id", "?") for t in trips)
    print("routes:", routes.most_common(30))
    nstops = sum(len(t["stops"]) for t in trips)
    print("stop_time_updates:", nstops)
    t = next((t for t in trips if t["stops"]), None)
    if t:
        print("sample trip:", {k: v for k, v in t.items() if k != "stops"})
        for s in t["stops"][:4]:
            print("   ", s)
    ids = collections.Counter(s.get("stop_id", "?") for t in trips for s in t["stops"])
    print("distinct stop_ids:", len(ids), "sample:", list(ids)[:12])
    now = int(time.time())
    print("now:", now)
