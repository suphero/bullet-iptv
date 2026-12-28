#!/usr/bin/env python3
"""Attacks the real box's link. Needs the pairing that boxctl made. usage: test_link.py ['iptvbox://…' fresh code]"""
import json, os, socket, ssl, struct, sys, threading, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import boxctl

P = json.load(open(boxctl.FILE)); bad = 0
def check(name, ok):
    global bad
    bad += not ok; print('ok  ' if ok else 'FAIL', name, flush=True)
def box(): return boxctl.Box(P['host'], P['port'], P['fingerprint'])
def refused(b):
    """Nothing but `no`, then the end of the line."""
    try:
        r = b.hear()
        return r is None or (r == {'t': 'no'} and b.hear() is None)
    except (ConnectionError, ssl.SSLError): return True

phone = boxctl.hello()
alive = lambda: phone.ask({'t': 'pause'}) is not None

b = box(); b.say({'t': 'stop'}); check('a command without pairing', refused(b))
b = box(); b.say({'t': 'hello', 'token': 'x' * 43}); check('a wrong token', refused(b))
b = box(); b.say({'t': 'pair', 'k': 'x' * 22, 'name': 'X'}); check('a wrong code', refused(b))
b = box(); b.raw(struct.pack('>I', 0x7fffffff)); check('a frame of 2 GB', refused(b))
b = box(); b.raw(struct.pack('>I', 5000) + b'x' * 5000); check('a stranger with 5 KB', refused(b))
b = box(); b.raw(struct.pack('>I', 3) + b'\xff\xfe{'); check('not JSON', refused(b))
try: boxctl.Box(P['host'], P['port'], 'A' * 43); check('a wrong fingerprint', False)
except SystemExit: check('a wrong fingerprint', True)
s = socket.create_connection((P['host'], P['port']), 5); s.sendall(b'GET / HTTP/1.0\r\n\r\n'); s.settimeout(12)
try: r = s.recv(200); check('plain HTTP learns nothing', b'HTTP' not in r and len(r) < 20)
except OSError: check('plain HTTP learns nothing', True)

b = box(); t = time.time(); b.raw(struct.pack('>I', 100) + b'{'); b.s.settimeout(20); r = refused(b)
check('a cut frame is closed in 10 s (%.1f)' % (time.time() - t), r and time.time() - t < 12)

crowd = []
def join():
    try: crowd.append(socket.create_connection((P['host'], P['port']), 5))
    except OSError: pass
ts = [threading.Thread(target=join) for _ in range(20)]; [t.start() for t in ts]; [t.join() for t in ts]
t = time.time(); check('the paired phone works beside 20 strangers', alive()); check('and at once (%.0f ms)' % ((time.time() - t) * 1000), time.time() - t < .3)
for c in crowd: c.close()
time.sleep(1); boxctl.hello(); check('a phone can join after the crowd', True)
big = {'t': 'x', 'd': 'y' * 900_000}; check('a paired phone may send 900 KB', phone.ask(big)['t'] == 'error')
check('the first line is still alive', alive())
print('failed', bad); sys.exit(bad > 0)
