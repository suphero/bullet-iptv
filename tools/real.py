#!/usr/bin/env python3
"""Opens real records of the list on the paired box, one at a time, and prints numbers only: no names, no addresses.
usage: real.py <list.m3u> <record,record,…> [seconds each]      records count from 0 in the order of the list
       real.py <list.m3u> swap <record,record>                  ten quick changes between two channels"""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from boxctl import hello

urls = [l.strip() for l in open(sys.argv[1], encoding='utf8', errors='replace') if l.strip() and not l.startswith('#')]
b = hello()
def kind(u): p = u.rsplit('/', 1)[-1]; return p.rsplit('.', 1)[-1].lower() if '.' in p else 'live'
def play(n):
    u = urls[n]; live = '/movie/' not in u and '/series/' not in u
    b.ask({'t': 'play', 'index': 0, 'from': 0, 'items': [{'key': 'test:%d' % n, 'title': 'Deneme %d' % n, 'url': u, 'live': live}]}); return kind(u), live
def wait(phases, seconds):
    t = time.time(); b.s.settimeout(seconds)
    try:
        while time.time() - t < seconds:
            m = b.hear()
            if m['t'] == 'state' and m['phase'] in phases: return m, time.time() - t
    except TimeoutError: pass
    return None, seconds
if sys.argv[2] == 'swap':
    two = [int(x) for x in sys.argv[3].split(',')]; ts = []
    for i in range(10):
        play(two[i % 2]); m, t = wait(('playing', 'failed'), 30); ts.append(t); print('change %d: %s %s %.1f s' % (i + 1, m and m['phase'], (m or {}).get('why', ''), t), flush=True); time.sleep(1.5)
else:
    each = float(sys.argv[3]) if len(sys.argv) > 3 else 8; good = 0; recs = [int(x) for x in sys.argv[2].split(',')]
    for i, n in enumerate(recs):
        b.ask({'t': 'numbers'}); k, live = play(n); m, t = wait(('playing', 'failed'), 35)
        if not m or m['phase'] == 'failed': print('%2d %-5s %-4s FAILED %s %.1f s' % (i + 1, k, 'live' if live else 'film', m and m.get('why'), t), flush=True); continue
        b.ask({'t': 'numbers'}); time.sleep(each); q = b.ask({'t': 'numbers'}); tr = []; b.ask({'t': 'pause'}, tr.append); s = m if not tr else tr[-1]; good += 1
        print('%2d %-5s %-4s first %.1f s  seen %d lost %d  %s dB  sound %s of %d, subtitles %s of %d' % (i + 1, k, 'live' if live else 'film', t, q['seen'], q['lost'], 'no' if q['db'] is None else round(q['db']),
              [a['lang'] for a in s['audio'] if a['on']], len(s['audio']), [a['lang'] for a in s['subs'] if a['on']], len(s['subs'])), flush=True)
    print('opened %d of %d' % (good, len(recs)))
b.ask({'t': 'stop'})
