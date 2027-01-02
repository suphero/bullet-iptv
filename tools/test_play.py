#!/usr/bin/env python3
"""Plays the clips of clips.sh from server.py on the paired box and checks what it reports.
usage: test_play.py <server as the box sees it> <server as this computer sees it> formats|errors|breaks|swap|list|stops|tracks|park"""
import json, os, select, sys, time, urllib.request
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from boxctl import hello, play, until

U, HERE, PART = sys.argv[1:4]; b = hello(); bad = 0
def check(name, ok, more=''):
    global bad
    bad += not ok; print('ok  ' if ok else 'FAIL', name, more, flush=True)
def get(p): return urllib.request.urlopen(HERE + p, timeout=5).read()
def count(): return json.loads(get('/open'))
def numbers(): return b.ask({'t': 'numbers'})
def on(tracks): return [t['lang'] for t in tracks if t['on']]
def rest(s):
    """Listens while time passes, so that no state piles up."""
    end = time.time() + s; last = None
    while (left := end - time.time()) > 0:
        # Waits for the first byte only: giving up inside a message would lose the thread.
        if b.s.pending() or select.select([b.s], [], [], left)[0]: b.s.settimeout(10); last = b.hear() or last
    return last
playing = lambda s: s['phase'] == 'playing'

if PART == 'formats':
    for f in ('aac.mp4', 'ac3.mkv', 'eac3.mkv', 'mp2.ts', 'two.mkv', 'foreign.mkv', 'mp2.avi'):
        numbers(); a = numbers(); play(b, U + '/f/' + f, **{'from': 0}); s, t = until(b, playing); numbers(); rest(5); n = numbers()
        lost = n['lost'] / max(1, n['seen'] + n['lost'])
        check(f, n['seen'] > 80 and lost <= .01 and (n['db'] or -99) > -60, 'first %.1f s, seen %d lost %d, %.0f dB' % (t, n['seen'], n['lost'], n['db'] or -99))
        if f == 'two.mkv':
            s = b.ask({'t': 'pause'}) and until(b, lambda s: s['phase'] == 'paused')[0]
            check('Turkish sound, no subtitles', on(s['audio']) == ['tr'] and on(s['subs']) == [], str((on(s['audio']), on(s['subs']))))
        if f == 'foreign.mkv':
            s = b.ask({'t': 'pause'}) and until(b, lambda s: s['phase'] == 'paused')[0]
            check('foreign sound, Turkish subtitles', on(s['audio']) == ['en'] and on(s['subs']) == ['tr'], str((on(s['audio']), on(s['subs']))))
if PART == 'errors':
    for path, why in (('/code/403', 'refused'), ('/code/404', 'not_found'), ('/code/503', 'unavailable'), ('/f/tr.srt', 'unsupported')):
        play(b, U + path); s, t = until(b, lambda s: s['phase'] == 'failed'); check(path, s.get('why') == why, '%s after %.1f s' % (s.get('why'), t))
    play(b, U + '/slow/60/aac.mp4'); s, t = until(b, lambda s: s['phase'] == 'failed', 45); check('a silent server is given up', t < 35, '%s after %.1f s' % (s['why'], t))
    play(b, U + '/f/aac.mp4'); until(b, playing); check('and a good stream plays afterwards', True)
if PART == 'breaks':
    play(b, U + '/live/mp2.ts', live=True); until(b, playing); rest(4); get('/down?s=4'); s, _ = until(b, lambda s: s['phase'] == 'waiting' and s.get('why'))
    s, t = until(b, playing, 30); check('a channel comes back after 4 s without a server', True, '%.1f s' % t)
    play(b, U + '/cut/3/aac.mp4', **{'from': 0}); until(b, playing); rest(1); s = b.ask({'t': 'seek', 'pos': 60000}); until(b, lambda s: s['pos'] >= 60000); m = rest(12)
    s = b.ask({'t': 'pause'}) and until(b, lambda s: s['phase'] in ('paused', 'waiting', 'failed'))[0]
    check('a film the server keeps cutting goes on from its place', s['pos'] > 63000 and s['phase'] != 'failed', '%s at %d' % (s['phase'], s['pos']))
if PART == 'swap':
    count(); rest(1); count()
    for i in range(10): play(b, U + '/slow/2/aac.mp4'); rest(.3); play(b, U + '/f/' + ('aac.mp4', 'two.mkv')[i % 2], **{'from': 0}); until(b, playing)
    c = count(); check('one answered stream at a time through 10 quick changes', c['most'] <= 1, str(c))
    b.ask({'t': 'stop'}); time.sleep(.5); check('stop closes the connection', count()['now'] == 0)
if PART == 'list':
    items = [{'key': 'test:e%d' % i, 'title': 'Bölüm %d' % i, 'url': U + '/f/short.mkv'} for i in (1, 2)]
    b.ask({'t': 'play', 'items': items, 'index': 0, 'from': 0}); until(b, playing); s, t = until(b, lambda s: 'countdown' in s, 25); check('a countdown at the end', s['next'] == 'Bölüm 2', '%d s' % s['countdown'])
    s, t = until(b, lambda s: s['key'] == 'test:e2' and playing(s), 20); check('the next episode starts by itself', 9 < t < 14, '%.1f s' % t)
    play(b, U + '/f/two.mkv', **{'from': 80000}); until(b, playing); rest(11); b.ask({'t': 'stop'}); play(b, U + '/f/two.mkv'); s, _ = until(b, playing); check('goes on where it was left', 88000 < s['pos'] < 96000, str(s['pos']))
    p = b.ask({'t': 'positions', 'since': 0}); check('the places can be fetched', any(x['key'] == 'test:e1' and x['watched'] for x in p['all']))
if PART == 'stops':
    idle = lambda s: s['phase'] == 'idle'; c = lambda: b.ask({'t': 'pause'}) and until(b, lambda s: s['phase'] == 'paused')
    for name, path, ready in (('playing', '/f/aac.mp4', lambda: until(b, playing)), ('paused', '/f/aac.mp4', lambda: until(b, playing) and c()), ('opening', '/slow/3/aac.mp4', lambda: rest(1)),
                              ('failed', '/code/404', lambda: until(b, lambda s: s['phase'] == 'failed')), ('ended', '/f/short.mkv', lambda: until(b, playing) and b.ask({'t': 'seek', 'pos': 11000}) and until(b, lambda s: s['phase'] == 'ended'))):
        play(b, U + path, **{'from': 0}); ready(); got = []; b.ask({'t': 'stop'}, got.append); z = time.time(); n = next((time.time() - z for _ in range(100) if count()['now'] == 0 or time.sleep(.02)), 9); s, t = next(((m, 0) for m in got if m['t'] == 'state' and idle(m)), None) or until(b, idle, 3)
        check('stop while %s is told' % name, t < .3, '%.2f s' % t)
        if name != 'opening': check('  and the server sees the connection closed', n < .3, '%.2f s after the answer' % n)
    m = rest(7); check('nothing more is said afterwards', m is None, str(m)[:80])
    play(b, U + '/live/mp2.ts', live=True); until(b, playing); b.ask({'t': 'pause'}); rest(1); check('a paused channel frees the connection', count()['now'] == 0)
    b.ask({'t': 'resume'}); s, t = until(b, playing); check('and comes back', True, '%.1f s' % t)
    play(b, U + '/f/x.mpd'); s, _ = until(b, lambda s: s['phase'] == 'failed'); check('an unknown kind of address is refused', s['why'] == 'unsupported')
    play(b, U + '/f/hls.m3u8'); until(b, playing); check('HLS plays', True)
if PART == 'tracks':
    for f in ('two.mkv', 'same.mkv'):
        which = lambda s: [[i for i, t in enumerate(s[k]) if t['on']] for k in ('audio', 'subs')]
        def begin(): play(b, U + '/f/' + f, **{'from': 0}); until(b, lambda s: playing(s) and s['audio']); return rest(6)
        for a in (0, 1):
            s = begin(); b.ask({'t': 'audio', 'id': s['audio'][a]['id']}); b.ask({'t': 'subtitle', 'id': s['subs'][1]['id']}); rest(1); b.ask({'t': 'stop'})
            s = begin(); check('%s keeps sound %d and its subtitles when played again' % (f, a), which(s) == [[a], [1]], str(which(s)))
if PART == 'park':
    play(b, U + '/f/two.mkv', **{'from': 30000}); until(b, playing); s, _ = b.ask({'t': 'pause'}) and until(b, lambda s: s['phase'] == 'paused'); [(rest(17), b.ask({'t': 'phones'})) for _ in range(10)]; a = count()['now']; rest(15); b.ask({'t': 'phones'}); z = count()['now']
    check('a long pause frees the connection', z == 0, 'before %d after %d' % (a, z)); b.ask({'t': 'resume'}); r, t = until(b, playing); check('and goes on at the same place', abs(r['pos'] - s['pos']) < 2000, '%d -> %d after %.1f s' % (s['pos'], r['pos'], t))
b.ask({'t': 'stop'}); print('failed', bad); sys.exit(bad > 0)
