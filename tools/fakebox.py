#!/usr/bin/env python3
"""A box to try the phones against, on this computer. Speaks docs/protocol.md; plays nothing.

  fakebox.py [--port 27801] [--slow MS] [--drop N] [--refuse] [--seconds 600]

--slow    waits before every answer
--drop    closes the connection after every N commands
--refuse  says no to every greeting, like a box that forgot the phone
Prints the text of its code on the first line. The code can be used again and again, unlike the box's.
"""
import argparse, base64, hashlib, json, os, socket, ssl, struct, subprocess, sys, tempfile, threading, time

a = argparse.ArgumentParser()
a.add_argument('--port', type=int, default=27801); a.add_argument('--slow', type=int, default=0)
a.add_argument('--drop', type=int, default=0); a.add_argument('--refuse', action='store_true')
a.add_argument('--seconds', type=int, default=600); a.add_argument('--host')
a.add_argument('--guide', help='a small guide from `listcli small`; the box has it once an address is given')
a = a.parse_args()

dir = tempfile.mkdtemp()
key, cert = os.path.join(dir, 'k.pem'), os.path.join(dir, 'c.pem')
subprocess.run(['openssl', 'req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes', '-keyout', key,
                '-out', cert, '-days', '2', '-subj', '/CN=fakebox'], check=True, capture_output=True)
der = ssl.PEM_cert_to_DER_cert(open(cert).read())
PRINT = base64.urlsafe_b64encode(hashlib.sha256(der).digest()).decode().rstrip('=')
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); ctx.load_cert_chain(cert, key)


def address():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.connect(('192.0.2.1', 9)); return s.getsockname()[0]


lock = threading.RLock(); clients = set(); tokens = {'fake-token'}
play = {'phase': 'idle', 'items': [], 'i': 0, 'pos': 0, 'since': 0.0, 'vol': 40, 'size': 1, 'lang': 'en', 'audio': 1, 'sub': -1, 'seq': 0}


def pos():
    return int(play['pos'] + (time.time() - play['since']) * 1000) if play['phase'] == 'playing' else play['pos']


def state():
    play['seq'] += 1
    m = {'t': 'state', 'seq': play['seq'], 'phase': play['phase'], 'vol': play['vol'], 'size': play['size'], 'lang': play['lang']}
    if play['phase'] != 'idle':
        it = play['items'][play['i']]
        m.update(key=it['key'], title=it['title'], sub=it.get('sub', ''), live=it.get('live', False), pos=pos(), dur=0 if it.get('live') else 2880000,
                 audio=[{'id': 1, 'lang': 'tr', 'name': 'Türkçe', 'on': play['audio'] == 1}, {'id': 2, 'lang': 'en', 'name': 'İngilizce', 'on': play['audio'] == 2}],
                 subs=[{'id': 3, 'lang': 'tr', 'name': 'Türkçe', 'on': play['sub'] == 3}])
        if play['i'] + 1 < len(play['items']): m['next'] = play['items'][play['i'] + 1]['title']
    return m


class Client:
    def __init__(self, s): self.s, self.up = s, False
    def say(self, m):
        b = json.dumps(m, ensure_ascii=False).encode()
        with lock: self.s.sendall(struct.pack('>I', len(b)) + b)
    def exactly(self, n):
        b = b''
        while len(b) < n:
            c = self.s.recv(n - len(b))
            if not c: raise EOFError
            b += c
        return b
    def hear(self): return json.loads(self.exactly(struct.unpack('>I', self.exactly(4))[0]))


def tell():
    m = state()
    for c in list(clients):
        try: c.say(m)
        except OSError: clients.discard(c)


def go(phase, at=None):
    play.update(pos=pos() if at is None else at, since=time.time(), phase=phase)


# What the phones share, with the rules of box/.../data/Shared.kt and play/Positions.kt.
house = {'rev': 0, 'fav': [], 'recent': [], 'hidden': {}, 'place': {}, 'last': 0}


def shared():
    return {'t': 'shared', 'rev': house['rev'], 'fav': house['fav'], 'recent': house['recent'],
            'hidden': [{'kind': k, 'name': n, 'on': on} for (k, n), on in house['hidden'].items()]}


lists = {'data': b'', 'version': 0, 'url': '', 'every': 24, 'last': 0, 'why': '', 'asks': 0}


def code(): return 'iptvbox://pair?h=%s&p=%d&f=%s&k=fake-key&i=fakebox' % (a.host or address(), a.port, PRINT)


def list_info():
    d = lists['data']
    out = {'t': 'list_info', 'version': lists['version'], 'size': len(d), 'sha': hashlib.sha256(d).hexdigest() if d else '', 'count': d.count(b'#EXTINF'),
           'has_url': bool(lists['url']), 'every': lists['every'], 'last': lists['last'], 'why': lists['why'], 'busy': False}
    return {**out, 'asks': lists['asks']} if lists['asks'] else out


def renew():
    import urllib.request
    try:
        d = urllib.request.urlopen(lists['url'], timeout=10).read()
        if d != lists['data']: lists.update(data=d, version=lists['version'] + 1)
        lists.update(last=int(time.time() * 1000), why='')
    except OSError: lists['why'] = 'unavailable'
    for x in list(clients): x.say(list_info())


tv_guide = {'data': b'', 'version': 0, 'urls': [], 'last': 0, 'why': ''}


def guide_info():
    d = tv_guide['data']
    return {'t': 'guide_info', 'version': tv_guide['version'], 'size': len(d), 'sha': hashlib.sha256(d).hexdigest() if d else '', 'from_list': False,
            'has_url': bool(tv_guide['urls']), 'last': tv_guide['last'], 'why': tv_guide['why'], 'busy': False}


def renew_guide():
    """Fetches nothing: the guide is the file given with --guide."""
    if not tv_guide['urls']: return
    if a.guide: tv_guide.update(data=open(a.guide, 'rb').read(), version=tv_guide['version'] + 1, last=int(time.time() * 1000), why='')
    else: tv_guide['why'] = 'unavailable'
    for x in list(clients): x.say(guide_info())


def move(c, m):
    """list_get, guide_get and list_put, which take the connection over."""
    if m['t'] == 'guide_get':
        d = tv_guide['data']
        if not d: c.say({'t': 'error', 'why': 'none'}); return
        c.say({'t': 'guide', 'version': tv_guide['version'], 'size': len(d), 'sha': hashlib.sha256(d).hexdigest()})
        for i in range(0, len(d), 262144): p = d[i:i + 262144]; c.s.sendall(struct.pack('>I', len(p)) + p)
        return
    if m['t'] == 'list_get':
        d = lists['data']
        c.say({'t': 'list', 'version': lists['version'], 'size': len(d), 'sha': hashlib.sha256(d).hexdigest()})
        for i in range(0, len(d), 262144): p = d[i:i + 262144]; c.s.sendall(struct.pack('>I', len(p)) + p)
        return
    c.say({'t': 'go'}); d = b''
    while len(d) < m['size']: d += c.exactly(struct.unpack('>I', c.exactly(4))[0])
    good = hashlib.sha256(d).hexdigest() == m['sha']
    if good: lists.update(data=d, version=lists['version'] + 1)
    c.say({'t': 'ok'} if good else {'t': 'error', 'why': 'cut'}); print('list taken', len(d), good, flush=True)
    for x in list(clients): x.say(list_info())


def housework(m):
    """The answer to a command about the shared data, and whether every phone has to hear of it."""
    t, ok = m['t'], {'t': 'ok', 'n': m['n']}
    before = json.dumps(shared())
    if t == 'list_info': return {**list_info(), 'n': m['n']}, False
    if t == 'list_url':
        lists.update(every=m['every'], **({'url': m['url']} if 'url' in m else {}))
        if 'url' in m: threading.Timer(0.5, renew).start()
        return ok, False
    if t == 'list_refresh': threading.Timer(0.5, renew).start(); return ok, False
    if t == 'list_forget': lists['url'] = ''; return ok, False
    if t == 'guide_info': return {**guide_info(), 'n': m['n']}, False
    if t == 'guide_urls':
        good = isinstance(m.get('urls'), list) and len(m['urls']) <= 4 and all(u.startswith(('http://', 'https://')) for u in m['urls'])
        if not good: return {'t': 'error', 'why': 'bad', 'n': m['n']}, False
        tv_guide['urls'] = m['urls']; threading.Timer(0.5, renew_guide).start(); return ok, False
    if t == 'guide_refresh':
        if not tv_guide['urls']: return {'t': 'error', 'why': 'no_url', 'n': m['n']}, False
        threading.Timer(0.5, renew_guide).start(); return ok, False
    if t == 'invite': return {'t': 'invited', 'n': m['n'], 'link': code()}, False
    if t == 'shared': return {**shared(), 'n': m['n']}, False
    if t == 'positions': return {'t': 'positions', 'n': m['n'], 'all': [p for p in house['place'].values() if p['rev'] > m['since']]}, False
    if t == 'fav':
        house['fav'] = ([m['key']] if m['on'] else []) + [k for k in house['fav'] if k != m['key']]
    elif t == 'seen': house['recent'] = ([m['key']] + [k for k in house['recent'] if k != m['key']])[:50]
    elif t == 'hide':
        for n in m['names']: house['hidden'][(m['kind'], n)] = m['on']
    elif t == 'place':
        old = house['place'].get(m['key'])
        if not old or old['at'] < m['at']:
            house['last'] += 1; house['place'][m['key']] = {k: m[k] for k in ('key', 'pos', 'dur', 'at')} | {'rev': house['last']}
        return ok, False
    else: return None, False
    if json.dumps(shared()) == before: return ok, False
    house['rev'] += 1
    return ok, True


def command(m):
    t = m['t']
    if t == 'play':
        play.update(items=m['items'], i=m['index']); go('opening', m.get('from', 0)); tell()
        threading.Timer(0.4, lambda: (go('playing') if play['phase'] == 'opening' else None, tell())).start()
        return None
    if t == 'volume': play['vol'] = m['level']; return None
    if play['phase'] == 'idle': return 'idle'
    if t == 'pause': go('paused')
    elif t == 'resume': go('playing')
    elif t == 'stop': play.update(phase='idle', items=[])
    elif t in ('seek', 'skip'):
        if play['items'][play['i']].get('live'): return 'live'
        go(play['phase'], max(0, m['pos'] if t == 'seek' else pos() + m['delta']))
    elif t in ('next', 'prev'):
        i = play['i'] + (1 if t == 'next' else -1)
        if not 0 <= i < len(play['items']): return 'end'
        play['i'] = i; go('playing', 0)
    elif t == 'audio': play['audio'] = m['id']
    elif t == 'subtitle': play['sub'] = m['id']
    elif t == 'speak': play['lang'] = m['lang']
    elif t == 'subsize': play['size'] = m['size']
    elif t != 'cancel_next': return 'unknown'


def serve(raw):
    c, n = None, 0
    try:
        c = Client(ctx.wrap_socket(raw, server_side=True)); m = c.hear()
        print('heard', m['t'], flush=True)
        if a.refuse or not (m['t'] == 'pair' and m.get('k') == 'fake-key' or m['t'] == 'hello' and m.get('token') in tokens): c.say({'t': 'no'}); return
        c.say({'t': 'paired', 'id': 'phone', 'token': 'fake-token'} if m['t'] == 'pair' else {'t': 'welcome'})
        clients.add(c); c.say(state())
        while True:
            m = c.hear()
            if m['t'] == 'ping': c.say({'t': 'pong'}); continue
            if m['t'] in ('list_get', 'list_put', 'guide_get'): clients.discard(c); print(m['t'], flush=True); move(c, m); return
            n += 1; print('command', m['t'], m.get('n'), len(m.get('items', [])), flush=True)
            if a.slow: time.sleep(a.slow / 1000)
            if a.drop and n % a.drop == 0: print('dropped', flush=True); return
            answer, news = housework(m)
            if answer:
                c.say(answer)
                for x in list(clients) if news else []: x.say(shared())
                continue
            why = command(m)
            c.say({'t': 'error', 'n': m['n'], 'why': why} if why else {'t': 'ok', 'n': m['n']})
            tell()
    except (OSError, EOFError, ValueError): print('gone', flush=True)
    finally:
        clients.discard(c)
        try: (c.s if c else raw).close()
        except OSError: pass


l = socket.create_server(('0.0.0.0', a.port)); l.settimeout(1)
print(code(), flush=True)
end = time.time() + a.seconds
while time.time() < end:
    try: s, _ = l.accept()
    except socket.timeout: continue
    s.settimeout(90); threading.Thread(target=serve, args=(s,), daemon=True).start()
