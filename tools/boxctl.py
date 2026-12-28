#!/usr/bin/env python3
"""Drives the box from a computer, the way a phone will.

  boxctl.py pair 'iptvbox://pair?h=…&p=…&f=…&k=…&i=…' [name]
  boxctl.py send '{"t":"pause"}'        one command and its answer
  boxctl.py watch [seconds]             every state the box reports
  boxctl.py put FILE | get FILE         gives the box a list, or takes it
"""
import base64, hashlib, json, os, socket, ssl, struct, sys, time
from urllib.parse import parse_qs, urlsplit

HOME = os.path.expanduser('~/.config/iptv-box')
FILE = os.environ.get('BOXCTL_FILE') or os.path.join(HOME, 'pairing.json')


class Box:
    def __init__(self, host, port, fingerprint, timeout=10):
        c = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        c.check_hostname = False
        c.verify_mode = ssl.CERT_NONE  # checked right below, by its hash
        self.s = c.wrap_socket(socket.create_connection((host, port), timeout))
        self.s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        seen = base64.urlsafe_b64encode(hashlib.sha256(self.s.getpeercert(True)).digest()).decode().rstrip('=')
        if seen != fingerprint:
            self.s.close()
            raise SystemExit('this is not the paired box')
        self.n = 0

    def raw(self, b): self.s.sendall(b)

    def say(self, m):
        b = json.dumps(m).encode()
        self.raw(struct.pack('>I', len(b)) + b)

    def exactly(self, n):
        b = b''
        while len(b) < n:
            c = self.s.recv(n - len(b))
            if not c: return None
            b += c
        return b

    def hear(self):
        h = self.exactly(4)
        b = h and self.exactly(struct.unpack('>I', h)[0])
        return json.loads(b) if b else None

    def ask(self, m, other=lambda m: None):
        """Sends a command and returns its answer; states heard meanwhile go to `other`."""
        self.n += 1
        self.say({**m, 'n': self.n})
        while (r := self.hear()) is not None:
            if r.get('n') == self.n: return r
            other(r)


def pair(text, name='Mac'):
    q = {k: v[0] for k, v in parse_qs(urlsplit(text).query).items()}
    b = Box(q['h'], int(q['p']), q['f'])
    b.say({'t': 'pair', 'k': q['k'], 'name': name})
    r = b.hear()
    if not r or r['t'] != 'paired': raise SystemExit('refused: %s' % r)
    os.makedirs(HOME, mode=0o700, exist_ok=True)
    with os.fdopen(os.open(FILE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), 'w') as f:
        json.dump({'host': q['h'], 'port': int(q['p']), 'fingerprint': q['f'], 'token': r['token'], 'id': r['id']}, f)
    return b


def hello():
    p = json.load(open(FILE))
    b = Box(p['host'], p['port'], p['fingerprint'])
    b.say({'t': 'hello', 'token': p['token']})
    r = b.hear()
    if not r or r['t'] != 'welcome': raise SystemExit('refused: %s' % r)
    return b


def play(b, *urls, live=False, **more):
    """Opens addresses as a list; the key is the file's name."""
    items = [{'key': 'test:' + u.rsplit('/', 1)[-1], 'title': u.rsplit('/', 1)[-1], 'sub': 'Deneme', 'url': u, 'live': live} for u in urls]
    return b.ask({'t': 'play', 'items': items, 'index': 0, **more})


def until(b, test, seconds=20):
    """Waits for a state that fits; returns it and the seconds it took."""
    t = time.time(); b.s.settimeout(seconds)
    while time.time() - t < seconds:
        m = b.hear()
        if m and m['t'] == 'state' and test(m): return m, time.time() - t
    raise SystemExit('nothing fitting came')


def bench(url, times=20):
    b, all = hello(), {}
    def step(name, m, test):
        t = time.time(); got = []
        b.ask(m, lambda s: got.append(s))
        if not any(s['t'] == 'state' and test(s) for s in got): until(b, test)
        all.setdefault(name, []).append((time.time() - t) * 1000)
    for i in range(times):
        t = time.time(); got = []
        items = [{'key': 'test:bench', 'title': 'bench', 'url': url}]
        step('play', {'t': 'play', 'items': items, 'index': 0, 'from': 0}, lambda s: s['phase'] == 'opening')
        until(b, lambda s: s['phase'] == 'playing'); all.setdefault('first picture', []).append((time.time() - t) * 1000)
        step('pause', {'t': 'pause'}, lambda s: s['phase'] == 'paused'); step('resume', {'t': 'resume'}, lambda s: s['phase'] == 'playing')
        step('seek', {'t': 'seek', 'pos': 30000}, lambda s: s['pos'] >= 30000); step('volume', {'t': 'volume', 'level': 40 + i % 2 * 20}, lambda s: s['vol'] == 40 + i % 2 * 20)
    b.ask({'t': 'stop'})
    for k, v in all.items(): v.sort(); print('%-14s median %4.0f ms  slowest %4.0f ms' % (k, v[len(v) // 2], v[-1]))


def put(path):
    """Gives the box a list."""
    b, data = hello(), open(path, 'rb').read()
    b.say({'t': 'list_put', 'size': len(data), 'sha': hashlib.sha256(data).hexdigest()})
    while (r := b.hear())['t'] not in ('go', 'error'): pass
    if r['t'] == 'error': return r
    for i in range(0, len(data), 256 * 1024):
        p = data[i:i + 256 * 1024]; b.raw(struct.pack('>I', len(p)) + p)
    return b.hear()


def get(path):
    """Takes the list from the box."""
    b, t = hello(), time.time()
    b.say({'t': 'list_get', 'from': 0})
    while (r := b.hear())['t'] not in ('list', 'error'): pass
    if r['t'] == 'error': return r
    data = bytearray()
    while len(data) < r['size']:
        h = b.exactly(4); p = h and b.exactly(struct.unpack('>I', h)[0])
        if not p: return 'cut'
        data += p
    open(path, 'wb').write(data)
    return {**r, 'right': hashlib.sha256(data).hexdigest() == r['sha'], 'seconds': round(time.time() - t, 1)}


if __name__ == '__main__':
    a = sys.argv[1:]
    if a[:1] == ['pair']: pair(*a[1:]); print('paired')
    elif a[:1] == ['put']: print(put(a[1]))
    elif a[:1] == ['get']: print(get(a[1]))
    elif a[:1] == ['send']: print(json.dumps(hello().ask(json.loads(a[1])), ensure_ascii=False))
    elif a[:1] == ['watch']:
        b, end = hello(), time.time() + float(a[1] if len(a) > 1 else 1e9)
        while time.time() < end and (m := b.hear()): print(json.dumps(m, ensure_ascii=False), flush=True)
    elif a[:1] == ['play']: print(play(hello(), *a[1:]))
    elif a[:1] == ['phones']: print(hello().ask({'t': 'phones'}))
    elif a[:1] == ['bench']: bench(a[1], int(a[2]) if len(a) > 2 else 20)
    else: print(__doc__); sys.exit(2)
