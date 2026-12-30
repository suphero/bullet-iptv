#!/usr/bin/env python3
"""Applies the rules of the list core a second time, in Python, and compares. Prints counts only.
usage: check_core.py <listcli> <list.m3u>"""
import collections, re, subprocess, sys, unicodedata

cli, path = sys.argv[1:3]
raw = open(path, 'rb').read()
recs, ext, pos = [], None, 0
for line in raw.split(b'\n'):
    at = pos; pos += len(line) + 1; s = line.strip()
    if s.startswith(b'#EXTINF'): ext = s.decode('utf8', 'replace')
    elif b'://' in s and ext:
        head, name = re.match(r'(#EXTINF:[^ ,]*(?:\s+[\w-]+="(?:[^"]|"(?!\s+[\w-]+="|\s*,))*")*)\s*,(.*)$', ext).groups()
        g = re.search(r'group-title="(.*?)"(?=\s+[\w-]+="|\s*$)', head); logo = re.search(r'tvg-logo="(.*?)"(?=\s+[\w-]+="|\s*$)', head)
        kind = 'E' if b'/series/' in s else 'F' if b'/movie/' in s else 'L'
        recs.append((kind, int(re.search(rb'(\d+)(?:\.\w+)?$', s)[1]), (g and g[1].strip()) or 'Diğer', name.strip(), at + line.index(s), len(s), len((logo and logo[1].strip() or '').encode())))
        ext = None

SMALL = str.maketrans('ıİłŁđĐøØ', 'iillddoo')
def fold(s): return ''.join(c for c in unicodedata.normalize('NFD', s.translate(SMALL)) if not unicodedata.combining(c)).lower()
B = r'[Bb][ÖöOo][Ll][ÜüUu][Mm]'
def split(n):
    m = re.search(r'(?<=[^\w])[Ss](\d{1,3})(?=(?:[Ee]\d{1,5})?(?!\w))', n)
    season = 0; number = None; show = n
    if m and n[:m.start()].strip(' -|:'):
        season, show, rest = int(m[1]), n[:m.start()], n[m.end():].lstrip(' -|:')
        e = re.match(r'(?:%s[ \-|:]*(\d{1,5})(?!\d)|[Ee](\d{1,5})(?!\w)|(\d{1,5})\.?[ \-|:]*%s(?!\w))' % (B, B), rest)
        number = int(next(x for x in e.groups() if x)) if e else None
        if number is None: # the usual servers write "Dizi S01 Dizi S01E05"
            for k in re.finditer(r'(?<![\w\'])[Ss](\d{1,3})(?!\d)[ \-|:]*(?:%s[ \-|:]*(\d{1,5})(?!\d)|[Ee](\d{1,5})(?!\w)|(\d{1,5})\.?[ \-|:]*%s(?!\w))' % (B, B), rest):
                if int(k[1]) == season: number = int(next(x for x in k.groups()[1:] if x)); break
    show = show.rstrip(' -|:'); t = re.sub(r'[ \-|:]TR$', '', show).rstrip(' -|:'); show = t or show
    y = re.search(r'\(((?:19|20)\d\d)\)$', show); year = 0
    if y and show[:y.start()].strip(' -|:'): year = int(y[1]); show = show[:y.start()].rstrip(' -|:')
    return show, year, season, number
shows = collections.OrderedDict()
for k, i, g, n, *_ in recs:
    if k != 'E': continue
    t, y, s, e = split(n); shows.setdefault((fold(t), y), (t, y, collections.defaultdict(list)))[2][s].append((e, i))
want = []
for t, y, ss in shows.values():
    row = [t, str(y)]
    for s in sorted(ss):
        eps = ss[s]
        if all(e is not None for e, _ in eps): eps = sorted(eps, key=lambda x: x[0])
        row.append('%d:%s' % (s, ''.join('%d,' % i for _, i in eps)))
    want.append(row)

R, S = [], []
for l in subprocess.run([cli, 'dump', path], capture_output=True, check=True).stdout.decode('utf8').split('\n'):
    p = l.split('\t')
    if p[0] == 'R': R.append((p[1], int(p[2]), p[3], p[4], int(p[5]), int(p[6]), int(p[7])))
    elif p[0] == 'S': S.append(p[1:])
def differ(a, b): return sum(x != y for x, y in zip(a, b)) + abs(len(a) - len(b))
print('records %d, groups %d, shows %d, seasons %d' % (len(R), len({(r[0], r[2]) for r in R}), len(S), sum(len(s) - 2 for s in S)))
print('records that differ %d, by field %s' % (differ(R, recs), [sum(a[i] != b[i] for a, b in zip(R, recs)) for i in range(7)]))
print('shows that differ %d of %d' % (differ(S, want), len(want)))

def adult(g): return re.match(r'XXX(?!\w)', g, re.I)
where = collections.defaultdict(set); names = collections.defaultdict(list); order = {k: i for i, k in enumerate(shows)}
flat = [(k, i, adult(g), fold(n), order[(fold(split(n)[0]), split(n)[1])] if k == 'E' else None) for k, i, g, n, *_ in recs]
seen = {f[4] for f in flat if f[4] is not None and not f[2]}; titles = [fold(v[0]) for v in shows.values()]
def rank(n, q, w): return 0 if n.startswith(q) else 1 if re.search(r'(?<![0-9a-z\u0080-\U0010ffff])' + re.escape(w[0]), n) else 2
Q = ['a', 'tr', 'the', 'bolum', 'tr bolum s01', 'şoför', 'zzzz', 'KAR', 'gece yol', '2023', 'night th', 'ç', 'trt', 'spor hd', '1 2 3']
bad = 0
for q, line in zip(Q, subprocess.run([cli, 'ids', path] + Q, capture_output=True, check=True).stdout.decode().splitlines()):
    f = ' '.join(fold(q).split()); w = f.split(); got = [int(x) for x in line.split()]; best = {'L': [], 'F': []}; sh = {}
    for s, t in enumerate(titles):
        if s in seen and all(x in t for x in w): sh[s] = (rank(t, f, w), 0, s)
    for at, (k, i, hid, n, s) in enumerate(flat):
        if hid or not all(x in n for x in w): continue
        if k == 'E': sh.setdefault(s, (3, at, s))
        else: best[k].append((rank(n, f, w), at, i))
    exp = [len(best['L']), len(best['F']), len(sh)] + [x[2] for v in (best['L'], best['F'], list(sh.values())) for x in sorted(v)[:200]]
    bad += got != exp
print('searches that differ %d of %d' % (bad, len(Q)))
sys.exit(R != recs or S != want or bad > 0)
