#!/usr/bin/env python3
"""Speaks to a Chromecast without any library. usage: castctl.py find | info HOST | matrix HOST BASE_URL name:type ... """
import json, re, socket, ssl, struct, subprocess, sys, time

CONN, BEAT, RECV, MEDIA = ('urn:x-cast:com.google.cast.' + n for n in ('tp.connection', 'tp.heartbeat', 'receiver', 'media'))
PLAYER = 'CC1AD845'  # Google's default receiver


def varint(n):
    out = b''
    while True:
        out += bytes([n & 127 | (128 if n > 127 else 0)]); n >>= 7
        if not n: return out


def pack(dst, ns, body):
    f = b'\x08\x00'
    for k, v in ((2, 'sender-0'), (3, dst), (4, ns)): v = v.encode(); f += bytes([k << 3 | 2]) + varint(len(v)) + v
    v = json.dumps(body).encode(); f += b'\x28\x00\x32' + varint(len(v)) + v
    return struct.pack('>I', len(f)) + f


def unpack(f):
    i, got = 0, {}
    def num():
        nonlocal i
        n = s = 0
        while True:
            b = f[i]; i += 1; n |= (b & 127) << s; s += 7
            if b < 128: return n
    while i < len(f):
        k = num()
        if k & 7 == 0: got[k >> 3] = num()
        else: n = num(); got[k >> 3] = f[i:i + n]; i += n
    return got[2].decode(), got[4].decode(), json.loads(got.get(6, b'{}') or b'{}')


class Cast:
    def __init__(self, host):
        c = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); c.check_hostname = False; c.verify_mode = ssl.CERT_NONE
        self.s = c.wrap_socket(socket.create_connection((host, 8009), 5)); self.s.settimeout(0.3)
        self.buf, self.n, self.app, self.media, self.device = b'', 0, None, None, None
        self.send('receiver-0', CONN, {'type': 'CONNECT'}); self.beat = time.time()

    def send(self, dst, ns, body, ask=False):
        if ask: self.n += 1; body = {**body, 'requestId': self.n}
        self.s.sendall(pack(dst, ns, body)); return self.n

    def pump(self, secs, until=lambda ns, m: False):
        end = time.time() + secs
        while time.time() < end:
            if time.time() - self.beat > 4: self.send('receiver-0', BEAT, {'type': 'PING'}); self.beat = time.time()
            try: d = self.s.recv(65536)
            except (TimeoutError, ssl.SSLWantReadError): continue
            if not d: raise ConnectionError('the Chromecast hung up')
            self.buf += d
            while len(self.buf) >= 4 and len(self.buf) >= 4 + (n := struct.unpack('>I', self.buf[:4])[0]):
                src, ns, m = unpack(self.buf[4:4 + n]); self.buf = self.buf[4 + n:]
                if m.get('type') == 'PING': self.send(src, BEAT, {'type': 'PONG'})
                if m.get('type') == 'RECEIVER_STATUS': self.device = m['status']
                if m.get('type') == 'MEDIA_STATUS' and m['status']: self.media = m['status'][0]
                if until(ns, m): return m
        return None

    def status(self):
        n = self.send('receiver-0', RECV, {'type': 'GET_STATUS'}, True)
        self.pump(5, lambda ns, m: m.get('requestId') == n); return self.device

    def launch(self):
        self.send('receiver-0', RECV, {'type': 'LAUNCH', 'appId': PLAYER}, True)
        self.pump(20, lambda ns, m: m.get('type') == 'RECEIVER_STATUS' and any(a['appId'] == PLAYER for a in m['status'].get('applications', [])))
        self.app = next(a for a in self.device['applications'] if a['appId'] == PLAYER); self.to = self.app['transportId']
        self.send(self.to, CONN, {'type': 'CONNECT'})

    def quit(self): self.send('receiver-0', RECV, {'type': 'STOP', 'sessionId': self.app['sessionId']}, True); self.pump(2)

    def ask(self, secs=4):
        n = self.send(self.to, MEDIA, {'type': 'GET_STATUS'}, True); self.pump(secs, lambda ns, m: m.get('requestId') == n); return self.media or {}

    def load(self, url, kind, live=False, extra={}, at=0):
        old = (self.media or {}).get('mediaSessionId'); self.media = None; t = time.time()  # the last clip's status may still be on its way
        n = self.send(self.to, MEDIA, {'type': 'LOAD', 'autoplay': True, 'currentTime': at, 'media': {'contentId': url, 'contentType': kind, 'streamType': 'LIVE' if live else 'BUFFERED', **extra}}, True)
        m = self.pump(12, lambda ns, m: (m.get('type') in ('LOAD_FAILED', 'LOAD_CANCELLED', 'INVALID_REQUEST') and m.get('requestId') == n) or (m.get('type') == 'MEDIA_STATUS' and m['status'] and m['status'][0]['mediaSessionId'] != old and (m['status'][0]['playerState'] == 'PLAYING' or m['status'][0].get('idleReason') == 'ERROR')))
        ok = bool(m and m.get('type') == 'MEDIA_STATUS' and self.media.get('playerState') == 'PLAYING')
        return ok, time.time() - t, 'ok' if ok else (m or {}).get('type', 'no answer') + ' ' + str((m or {}).get('detailedErrorCode', ''))

    def seek(self, to): self.send(self.to, MEDIA, {'type': 'SEEK', 'mediaSessionId': self.media['mediaSessionId'], 'currentTime': to}, True)


def find():
    try: out = subprocess.run(['dns-sd', '-Z', '_googlecast._tcp'], capture_output=True, text=True, timeout=4).stdout
    except subprocess.TimeoutExpired as e: out = (e.stdout or b'').decode()
    found = []
    for name, port, host in re.findall(r'^(\S+)\s+SRV\s+\d+\s+\d+\s+(\d+)\s+(\S+)', out, re.M):
        txt = next((l for l in out.splitlines() if l.startswith(name) and ' TXT ' in l.replace('\t', ' ')), '')
        md = re.search(r'"?md=([^"]*)"', txt)
        try: ip = subprocess.run(['dns-sd', '-G', 'v4', host.rstrip('.')], capture_output=True, text=True, timeout=2).stdout
        except subprocess.TimeoutExpired as e: ip = (e.stdout or b'').decode()
        ips = [a for a in re.findall(r'\b\d+\.\d+\.\d+\.\d+\b', ip) if a != '0.0.0.0']
        found.append((md and md.group(1), ips[0] if ips else None, int(port)))
    return found


def matrix(host, base, clips):
    c = Cast(host); d = c.status()
    if any(not a.get('isIdleScreen') for a in d.get('applications', [])): print('something else is on it:', [a.get('displayName') for a in d['applications']]); return 3
    loud = d['volume'].get('level'); c.launch()
    try:
        for clip in clips:
            name, kind = clip.split(':', 1); live = name.endswith('!'); name = name.rstrip('!')
            kind, _, fmt = kind.partition('+'); extra = {'hlsSegmentFormat': 'fmp4', 'hlsVideoSegmentFormat': 'fmp4'} if fmt == 'fmp4' else {}
            ok, took, why = c.load(f'{base}/{name}', kind, live, extra); row = f'{name:26} {kind:30} first={took:4.1f} {why}'
            if ok:
                a = c.ask().get('currentTime', 0); c.pump(4); b = c.ask(); row += f" moved={b.get('currentTime', 0) - a:.1f}/4 {b['playerState']}"
                v = b.get('videoInfo') or (b.get('media') or {}).get('videoInfo') or {}; row += f" picture={v.get('width')}x{v.get('height')} len={(b.get('media') or {}).get('duration')} tracks={[t.get('type') for t in (b.get('media') or {}).get('tracks', [])]}"
                if not live:
                    c.seek(40); t = time.time(); c.pump(8, lambda ns, m: m.get('type') == 'MEDIA_STATUS' and m['status'] and m['status'][0]['playerState'] == 'PLAYING' and m['status'][0].get('currentTime', 0) >= 38)
                    took = time.time() - t; c.pump(2.5); e = c.ask(); row += f" seek={e.get('currentTime', 0):.0f} {e.get('playerState')} {took:.1f}s"
            print(row, flush=True)
            if not ok: c.quit(); c.pump(1); c.launch()  # late errors of a failed clip would be taken for the next one's
    finally:
        c.quit(); print('volume before/after', loud, c.device['volume'].get('level'))


if __name__ == '__main__':
    if sys.argv[1] == 'find': print(find())
    elif sys.argv[1] == 'info': d = Cast(sys.argv[2]).status(); print(json.dumps({'apps': [(a.get('displayName'), a.get('isIdleScreen')) for a in d.get('applications', [])], 'volume': d['volume'], 'standby': d.get('isStandBy'), 'active': d.get('isActiveInput')}))
    else: sys.exit(matrix(sys.argv[2], sys.argv[3], sys.argv[4:]))
