#!/usr/bin/env python3
"""A bad-tempered stream server for tests. usage: server.py <folder> [port]
/f/<file>  the file, with ranges      /slow/<s>/<file>  answers after s seconds     /code/<n>  only that status
/live/<file>  a channel: the .ts at its own pace, without end     /cut/<s>/<file>  hangs up after s seconds, every time
/pace/<n>/<file>  sends n KB a second, with ranges
/down?s=<n>  refuses everything for n seconds     /open  {"now": answered streams, "most": .., "asked": ..}, then starts counting anew"""
import json, os, re, select, socket, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, parse_qs

ROOT = sys.argv[1]; lock = threading.Lock(); C = dict(now=0, most=0, asked=0); down = [0.0]

def say(what):
    if os.environ.get('TIMES'): print('%.3f %s %d' % (time.time(), what, C['now']), flush=True)

class H(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *a): pass
    def text(self, code, body=b''):
        self.send_response(code); self.send_header('Content-Length', str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        u = urlsplit(self.path); p = u.path.strip('/').split('/')
        if p[0] == 'open':
            with lock: b = json.dumps(C).encode(); C.update(most=C['now'], asked=0)
            return self.text(200, b)
        if p[0] == 'down': down[0] = time.time() + float(parse_qs(u.query)['s'][0]); return self.text(200)
        with lock: C['asked'] += 1
        if time.time() < down[0]: self.close_connection = True; return
        if p[0] == 'code': return self.text(int(p[1]))
        wait = float(p.pop(1)) if p[0] in ('slow', 'cut', 'pace') else 0
        if p[0] == 'slow':
            time.sleep(wait)
            if self.left(): self.close_connection = True; return
        path = os.path.join(ROOT, os.path.basename(p[-1]))
        if not os.path.exists(path): return self.text(404)
        with lock: C['now'] += 1; C['most'] = max(C['most'], C['now'])
        say('+')
        try: self.live(path) if p[0] == 'live' else self.file(path, wait if p[0] == 'cut' else 0, wait if p[0] == 'pace' else 0)
        except OSError: pass
        finally:
            self.close_connection = True
            with lock: C['now'] -= 1
            say('-')
    def left(self):
        """The other side has hung up."""
        try: return bool(select.select([self.connection], [], [], 0)[0]) and self.connection.recv(1, socket.MSG_PEEK) == b''
        except OSError: return True
    def file(self, path, cut, pace=0):
        n = os.path.getsize(path); m = re.match(r'bytes=(\d+)-(\d*)', self.headers.get('Range', '')); a = int(m[1]) if m else 0
        self.send_response(206 if m else 200); self.send_header('Accept-Ranges', 'bytes'); self.send_header('Connection', 'close')
        if m: self.send_header('Content-Range', 'bytes %d-%d/%d' % (a, n - 1, n))
        self.send_header('Content-Length', str(n - a)); self.end_headers(); t = time.time()
        with open(path, 'rb') as f:
            f.seek(a)
            while b := f.read(8192 if pace else 65536):
                if self.left(): return
                if time.time() < down[0] or (cut and time.time() - t > cut): return
                self.wfile.write(b)
                if cut: time.sleep(.05)
                if pace: time.sleep(max(0, t + (f.tell() - a) / pace / 1000 - time.time()))
    def live(self, path):
        n = os.path.getsize(path); rate = n / 60
        self.send_response(200); self.send_header('Content-Type', 'video/mp2t'); self.send_header('Connection', 'close'); self.end_headers()
        t = time.time(); sent = -3 * rate
        with open(path, 'rb') as f:
            while time.time() >= down[0]:
                b = f.read(188 * 200)
                if not b: f.seek(0); continue
                self.wfile.write(b); sent += len(b); until = t + sent / rate
                while (rest := until - time.time()) > 0:
                    if select.select([self.connection], [], [], rest)[0] and self.left(): return

ThreadingHTTPServer(('0.0.0.0', int(sys.argv[2]) if len(sys.argv) > 2 else 8770), H).serve_forever()
