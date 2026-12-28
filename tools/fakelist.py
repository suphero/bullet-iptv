#!/usr/bin/env python3
"""Writes a made-up list in the proportions of a real one. Same seed, same file.
usage: fakelist.py <out.m3u> <records> <seed>"""
import random, sys

out, count, seed = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
r = random.Random(seed)
A = 'kar deniz gece şehir yıldız gölge ışık çınar rüzgâr mahkûm son ilk büyük küçük kayıp gizli altın taş köprü oğul kış yaz İstanbul the of night river'.split()
B = 'Ada Yolu Evi Günü Savaşı Sırrı Öyküsü Şöförü Kapısı Bahçesi Adası Işığı House Story Return'.split()
def title(): return ' '.join(w[:1].upper() + w[1:] for w in r.sample(A, r.choice((1, 2, 2, 3)))) + ' ' + r.choice(B)
ids = iter(r.sample(range(1000, 9_000_000), count))
rows = []
def row(kind, name, group, logo=True):
    i = next(ids); path = {'L': '', 'F': 'movie/', 'E': 'series/'}[kind]; ext = '' if kind == 'L' else r.choice(('.mkv',) * 9 + ('.mp4',))
    pic = 'http://img.invalid/%d.jpg' % i if logo else ''
    rows.append('#EXTINF:-1 tvg-id="" tvg-name="%s" tvg-logo="%s" group-title="%s",%s\nhttp://tv.invalid:8080/%suser/pass/%d%s\n' % (name, pic, group, name, path, i, ext))

live, films = count * 95 // 1000, count * 172 // 1000
LG = ['TR | ULUSAL', 'TR | SPOR'] + ['%s | %s' % (c, k) for c in ('DE', 'USA', 'AR', 'EXYU', 'SP', 'IT') for k in ('NEWS', 'SPORT', 'KIDS', 'MOVIES')] + ['XXX | LIVE']
FG = ['TR | %s' % k for k in ('AKSİYON', 'DRAM', 'KOMEDİ', 'YERLİ', 'KORKU')] + ['EU | FILM', 'XXX | FILM']
EG = ['TR | %s' % k for k in ('DİZİ', 'YERLİ DİZİ', 'NETFLIX', 'BELGESEL', 'ANİME')]
for i in range(live): row('L', '%s: %s %s' % (r.choice(('TR', 'DE', 'USA')), title(), r.choice(('HD', 'FHD', '4K', ''))), r.choice(LG), r.random() < .8)
for i in range(films): row('F', title() + (' (%d)' % r.randint(1970, 2026) if r.random() < .64 else ''), r.choice(FG))
while len(rows) < count:
    name = title() + (' (%d)' % r.randint(1990, 2026) if r.random() < .87 else '') + (' TR' if r.random() < .93 else '')
    group = r.sample(EG, 2 if r.random() < .015 else 1)
    for s in range(1, r.choice((1, 1, 2, 3, 5)) + 1):
        style = r.choice('nnttm')
        for e in range(1, r.randint(4, 30) + 1):
            if len(rows) >= count: break
            numbered = style == 'n' or (style == 'm' and r.random() < .5)
            tail = r.choice(('Bölüm %d' % e, 'E%02d' % e, '%d. Bölüm' % e)) if numbered else title()
            row('E', '%s S%02d %s' % (name, s, tail), r.choice(group), r.random() < .55)
with open(out, 'w', encoding='utf8') as f:
    f.write('#EXTM3U\n'); f.writelines(rows)
