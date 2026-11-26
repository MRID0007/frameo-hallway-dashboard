"""relay.py: a local door to the frame's debug port that goes out the Wi-Fi interface, not the VPN.
   python3 -I relay.py [local port] [frame address] [frame port] [interface]
   Listens on 127.0.0.1 only. Nothing on the Mac's routing or VPN is changed."""
import socket, sys, threading
LPORT = int(sys.argv[1]) if len(sys.argv) > 1 else 5556
HOST = sys.argv[2] if len(sys.argv) > 2 else '192.0.2.10'     # (a placeholder: pass your frame's address)
PORT = int(sys.argv[3]) if len(sys.argv) > 3 else 5555
IFACE = sys.argv[4] if len(sys.argv) > 4 else 'en0'
IP_BOUND_IF = 25                                   # macOS: send this socket's traffic out one named interface
def pipe(a, b):
    try:
        while True:
            d = a.recv(65536)
            if not d: break
            b.sendall(d)
    except OSError: pass
    for s in (a, b):
        try: s.shutdown(socket.SHUT_RDWR)
        except OSError: pass
        s.close()
def serve(c):
    try:
        o = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        o.setsockopt(socket.IPPROTO_IP, IP_BOUND_IF, socket.if_nametoindex(IFACE))
        o.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1); c.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        o.settimeout(8); o.connect((HOST, PORT)); o.settimeout(None)
    except OSError as e:
        print('cannot reach the frame:', e, flush=True); c.close(); return
    threading.Thread(target=pipe, args=(c, o), daemon=True).start(); threading.Thread(target=pipe, args=(o, c), daemon=True).start()
ls = socket.socket(socket.AF_INET, socket.SOCK_STREAM); ls.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
ls.bind(('127.0.0.1', LPORT)); ls.listen(8)
print('relay 127.0.0.1:%d -> %s:%d via %s' % (LPORT, HOST, PORT, IFACE), flush=True)
while True:
    c, _ = ls.accept(); serve(c)
