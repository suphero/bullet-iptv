#!/usr/bin/env python3
"""Stands in for a Chromecast, so that the phones can be tried without a TV. It announces itself on the network, talks
like the default receiver, and fetches the pieces of the stream at the speed of playing.
usage: fakecast.py [--name NAME] [--port PORT] [--other SECONDS]   [--pictures DIR]
(--other: another app takes over after so long; --pictures: keeps the pictures it is given)
Lines on stdin: other | hang (drops the line) | quit"""
import argparse, json, os, re, socket, ssl, struct, subprocess, sys, tempfile, threading, time, urllib.parse, urllib.request
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from castctl import CONN, BEAT, RECV, MEDIA, PLAYER, unpack, varint

a = argparse.ArgumentParser(); a.add_argument('--pictures'); a.add_argument('--name', default='Deneme'); a.add_argument('--port', type=int, default=8019); a.add_argument('--other', type=float, default=0)
A = a.parse_args(); lock = threading.RLock(); T0 = time.time()


def note(*x): print(f'{time.time() - T0:7.2f}', *x, flush=True)


def pack(dst, ns, body):
    f = b'\x08\x00'
    for k, v in ((2, 'receiver-0'), (3, dst), (4, ns)): v = v.encode(); f += bytes([k << 3 | 2]) + varint(len(v)) + v
    v = json.dumps(body).encode(); f += b'\x28\x00\x32' + varint(len(v)) + v
    return struct.pack('>I', len(f)) + f


class TV:
    app, session, level, lines = None, 0, 0.35, []
    media, state, reason, base, since, dur, turn, live = 0, 'IDLE', None, 0.0, 0.0, 0.0, 0, False
    url, got, after, kind, shown = '', 0, 'PLAYING', '', 0
    told = {}  # what came with the film: every phone gets it back, as from the real one

    def at(self): return self.base + (time.time() - self.since if self.state == 'PLAYING' else 0)

    def receiver(self):
        apps = [{'appId': self.app, 'sessionId': f's{self.session}', 'transportId': f'web-{self.session}'}] if self.app else [{'appId': 'E8C28D3C', 'sessionId': 'idle', 'transportId': 'idle', 'isIdleScreen': True}]
        return {'type': 'RECEIVER_STATUS', 'status': {'volume': {'level': self.level, 'muted': False}, 'applications': apps}}

    def playing(self):
        if not self.media: return {'type': 'MEDIA_STATUS', 'status': []}
        m = {'mediaSessionId': self.media, 'playerState': self.state, 'currentTime': round(self.at(), 3), 'media': {**self.told, 'contentId': self.url, 'contentType': self.kind, **({} if self.live or self.kind == 'image/jpeg' else {'duration': self.dur})}}
        if self.state == 'IDLE': m['idleReason'] = self.reason; del m['media']
        return {'type': 'MEDIA_STATUS', 'status': [m]}

    def say(self, ns, body, **k):
        for l in list(self.lines): l.send(ns, {**body, **k})

    def turn_to(self, state, reason=None):
        self.base, self.since, self.state, self.reason = self.at(), time.time(), state, reason; note(state, reason or '', f'at={self.base:.1f}'); self.say(MEDIA, self.playing())


tv = TV()


def fetch(u):
    with urllib.request.urlopen(u, timeout=20) as r:
        assert r.headers.get('Access-Control-Allow-Origin') == '*', 'no CORS'
        return r.read()


def flow(turn, url):
    """One stream without end, read at 5 Mbit/s and up to 20 seconds ahead. Its real length is not known here."""
    t = time.time(); rate = 650_000; n = 0
    try:
        with urllib.request.urlopen(url, timeout=20) as r:
            while d := r.read(65536):
                with lock:
                    if turn != tv.turn: return
                    tv.got += len(d); n += len(d)
                    if n == len(d): tv.live = True; tv.base = 0; tv.since = time.time(); tv.turn_to(tv.after); note(f'picture after {time.time() - t:.2f} s, starts with {d[:4].hex()}')
                while True:
                    with lock:
                        if turn != tv.turn: return
                        if n / rate - tv.at() < 20: break
                    time.sleep(0.05)
        while True:
            with lock:
                if turn != tv.turn: return
                if tv.at() >= n / rate: tv.turn_to('IDLE', 'FINISHED'); return
            time.sleep(0.05)
    except Exception as e:
        note('player:', type(e).__name__)
        with lock:
            if turn == tv.turn: tv.turn_to('IDLE', 'ERROR')


def play(turn, url, start):
    """The player: list, header, pieces, up to 20 seconds ahead."""
    t = time.time()
    try:
        text = fetch(url).decode(); live = '#EXT-X-ENDLIST' not in text; base = url.rsplit('/', 1)[0] + '/'
        fetch(base + re.search(r'URI="([^"]+)"', text)[1]); lens = [float(x) for x in re.findall(r'#EXTINF:([\d.]+)', text)]; names = re.findall(r'^(\S+\.m4s)', text, re.M)
        with lock:
            if turn != tv.turn: return
            tv.live, tv.dur = live, sum(lens)
        if live: at, end = 0, 0.0
        else:
            at, end = 0, 0.0
            while at < len(lens) - 1 and end + lens[at] <= start: end += lens[at]; at += 1
        done, first = set(), True
        while True:
            with lock:
                if turn != tv.turn: return
                ahead = end - tv.at()
            if not live and at >= len(names):
                if ahead <= 0: 
                    with lock:
                        if turn == tv.turn: tv.turn_to('IDLE', 'FINISHED')
                    return
                time.sleep(0.05); continue
            if ahead > 20 and not first: time.sleep(0.1); continue
            if live:
                text = fetch(url).decode(); names = re.findall(r'^(\S+\.m4s)', text, re.M); lens = [float(x) for x in re.findall(r'#EXTINF:([\d.]+)', text)]
                new = [(n, l) for n, l in zip(names, lens) if n not in done]
                if not new: time.sleep(0.3); continue
                name, l = new[0]
            else: name, l = names[at], lens[at]
            d = fetch(base + name); done.add(name); at += 1; end += l
            with lock:
                if turn != tv.turn: return
                tv.got += len(d)
                if first: first = False; tv.base = start; tv.since = time.time(); tv.state = 'BUFFERING'; tv.turn_to('PLAYING'); note(f'picture after {time.time() - t:.2f} s')
    except Exception as e:
        note('player:', type(e).__name__, str(e)[:80].replace(url, '<address>'))
        with lock:
            if turn == tv.turn: tv.turn_to('IDLE', 'ERROR')


def picture(url):
    """Shown at once, as the real one does: PAUSED. Kept in the folder of --pictures."""
    tv.turn += 1; tv.media += 1; tv.url = url; tv.kind = 'image/jpeg'; tv.state = 'PAUSED'; tv.base = 0; tv.shown += 1; n = tv.shown

    def get():
        try: b = urllib.request.urlopen(url, timeout=5).read()
        except OSError as e: note('picture', n, 'failed', e); return
        note('picture', n, len(b), 'bytes')
        if A.pictures: open(f'{A.pictures}/p{n}.jpg', 'wb').write(b)
    threading.Thread(target=get, daemon=True).start()


class Line:
    def __init__(self, s): self.s, self.l = s, threading.Lock()

    def send(self, ns, body):
        try:
            with self.l: self.s.sendall(pack('*', ns, body))
        except OSError: pass

    def run(self):
        buf = b''
        with lock: tv.lines.append(self)
        note('phone connected')
        try:
            while d := self.s.recv(65536):
                buf += d
                while len(buf) >= 4 and len(buf) >= 4 + (n := struct.unpack('>I', buf[:4])[0]):
                    f = buf[4:4 + n]; buf = buf[4 + n:]; _, ns, m = unpack(f); self.take(ns, m)
        except OSError: pass
        with lock: tv.lines.remove(self)
        note('phone gone')

    def take(self, ns, m):
        t, r = m.get('type'), {'requestId': m.get('requestId', 0)}
        if t not in ('PING', 'PONG', 'GET_STATUS'): note('<', t, *(f'{k}={m[k]}' for k in ('currentTime', 'volume', 'sessionId') if k in m))
        with lock:
            if t == 'PING': self.send(BEAT, {'type': 'PONG'})
            elif ns == RECV:
                if t == 'LAUNCH': tv.app = m['appId']; tv.session += 1; tv.media = 0
                elif t == 'STOP': tv.app = None; tv.turn += 1; tv.media = 0; tv.state = 'IDLE'
                elif t == 'SET_VOLUME': tv.level = m['volume']['level']
                (self.send(RECV, {**tv.receiver(), **r}) if t == 'GET_STATUS' else tv.say(RECV, tv.receiver(), **r))
            elif ns == MEDIA:
                if t == 'LOAD' and m['media']['contentType'] == 'image/jpeg': picture(m['media']['contentId'])
                elif t == 'LOAD':
                    if tv.media and tv.state != 'IDLE': tv.turn_to('IDLE', 'INTERRUPTED')
                    x = m['media']; tv.told = {k: x[k] for k in ('metadata', 'customData') if k in x}; tv.kind = x['contentType']; ok = x.get('hlsSegmentFormat') == 'fmp4' and x.get('hlsVideoSegmentFormat') == 'fmp4'
                    tv.turn += 1; tv.media += 1; tv.url = x['contentId']; tv.state = 'BUFFERING'; tv.base = m.get('currentTime', 0); one = x['contentType'] == 'video/x-matroska'; tv.after = 'PLAYING' if m.get('autoplay', True) else 'PAUSED'; note('title', x.get('metadata', {}).get('title'), 'from ' + tv.url.rsplit('/', 1)[1] if one else 'fmp4' if ok else 'NOT FMP4')
                    threading.Thread(target=flow if one else play, args=(tv.turn, tv.url) if one else (tv.turn, tv.url, tv.base), daemon=True).start()
                elif t == 'SEEK': tv.turn += 1; tv.state = 'BUFFERING'; tv.base = m['currentTime']; threading.Thread(target=play, args=(tv.turn, tv.url, tv.base), daemon=True).start()
                elif t == 'PAUSE': tv.turn_to('PAUSED')
                elif t == 'PLAY': tv.turn_to('PLAYING')
                elif t == 'STOP': tv.turn += 1; tv.turn_to('IDLE', 'CANCELLED')
                self.send(MEDIA, {**tv.playing(), **r})


def other():
    with lock: note('another app takes over'); tv.app = 'YOUTUBE'; tv.session += 1; tv.turn += 1; tv.media = 0; tv.state = 'IDLE'; tv.say(RECV, tv.receiver())


def own_ip():
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as u: u.connect(('192.0.2.1', 9)); return u.getsockname()[0]


def main():
    d = tempfile.mkdtemp(); subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '30', '-subj', '/CN=fakecast', '-keyout', d + '/k', '-out', d + '/c'], check=True, capture_output=True)
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(d + '/c', d + '/k'); s = socket.create_server(('0.0.0.0', A.port))
    ad = subprocess.Popen(['dns-sd', '-P', 'fakecast', '_googlecast._tcp', 'local', str(A.port), 'fakecast.local', own_ip(), 'id=fakecast0001', 'fn=' + A.name, 'md=Stand-in', 'ca=4101'], stdout=subprocess.DEVNULL); note('ready')

    def doors():
        while True:
            k, _ = s.accept()
            try: k = c.wrap_socket(k, server_side=True)
            except OSError: continue
            threading.Thread(target=Line(k).run, daemon=True).start()
    threading.Thread(target=doors, daemon=True).start()
    if A.other: threading.Timer(A.other, other).start()
    try:
        for l in sys.stdin:
            l = l.strip()
            if l == 'other': other()
            elif l == 'hang':
                for x in list(tv.lines): x.s.shutdown(socket.SHUT_RDWR)
            elif l == 'quit': break
        else: threading.Event().wait()
    finally: ad.terminate(); note('fetched', tv.got)


if __name__ == '__main__': main()
