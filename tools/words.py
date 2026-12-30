#!/usr/bin/env python3
"""Makes phone/app/words.blood from the languages in phone/words and the version in VERSION, or in BULLET_VERSION. The builds run it. Run from the repo's root.

A language is one file, like de.json: the texts by their keys, and "language" with its own name. A text that it lacks is
taken from en.json. {0} stands for what is filled in. A text about a number may be {"one": "...", "other": "..."}.
Fails when the code asks for a key that en.json does not have, or when a language fills in other things than English."""
import json, os, pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
HOME = ROOT / 'phone/words'


def flat(path):
    out = {}
    for k, v in json.loads(path.read_text(encoding='utf8')).items():
        if isinstance(v, dict): out[k] = v['other']; out[k + '.one'] = v['one']
        else: out[k] = v
    return out


def fields(text): return sorted(set(re.findall(r'\{\d\}', text)))


english = flat(HOME / 'en.json')
others = {p.stem: flat(p) for p in sorted(HOME.glob('*.json')) if p.stem != 'en'}
wrong = []
for code, words in others.items():
    for k in words:
        base = english.get(k) or (english.get(k[:-4]) if k.endswith('.one') else None)
        if base is None: wrong.append(f'{code}.json: "{k}" is not in en.json')
        elif not set(fields(words[k])) <= set(fields(base)): wrong.append(f'{code}.json: "{k}" fills in {fields(words[k])}, English {fields(base)}')
    missing = [k for k in english if k not in words and not k.endswith('.one')]
    if missing: print(f'{code}.json lacks {len(missing)} texts, shown in English: {", ".join(missing[:5])}', file=sys.stderr)

ASKS = {'.blood': r'\.(?:say|say_with|count|toast)\((?:if [^{}]*\{ )?"([\w.]+)"(?: \} else \{ "([\w.]+)")?', '.m': r'\bwords\(@"([\w.]+)"', '.swift': r'\bwords\("([\w.]+)"', '.kt': r'\bSaid\.(?:say|count)\("([\w.]+)"'}
for path in [p for d in ('phone/app', 'phone/ios', 'phone/macos', 'phone/android/app/src', 'box/app/src/main') for p in (ROOT / d).rglob('*')]:
    if path.suffix not in ASKS or any(x in path.parts for x in ('vendor', 'build', 'host')) or 'DerivedData' in str(path): continue
    for n, line in enumerate(path.read_text(encoding='utf8').splitlines(), 1):
        for found in re.findall(ASKS[path.suffix], line):
            for k in (found if isinstance(found, tuple) else (found,)):
                if k and k not in english: wrong.append(f'{path.relative_to(ROOT)}:{n}: no text "{k}"')
if wrong: sys.exit('\n'.join(wrong))

q = lambda s: json.dumps(s, ensure_ascii=False).replace('$', '\\$')
names = [('en', english)] + list(others.items())
# "one" falls back to the same language's plain text, and only then to English.
text = lambda code, w, k: w.get(k) or (w.get(k[:-4]) if k.endswith('.one') else None) or english[k]
keys = sorted(english, key=lambda k: k.encode())
version = os.environ.get('BULLET_VERSION') or (ROOT / 'VERSION').read_text().strip()
out = ['/// Made by tools/words.py from phone/words and VERSION. Do not edit.', 'namespace phoneapp', '',
       f'const VERSION: str = {q(version)}', '',
       f'const LANGUAGES: [(str, str); {len(names)}] = [' + ', '.join(f'({q(c)}, {q(w.get("language", c))})' for c, w in names) + ']', '',
       f'const WORD_KEYS: [str; {len(keys)}] = [', *(f'    {q(k)},' for k in keys), ']', '',
       f'const WORDS: [[str; {len(names)}]; {len(keys)}] = [', *('    [' + ', '.join(q(text(c, w, k)) for c, w in names) + '],' for k in keys), ']', '']
made = ROOT / 'phone/app/words.blood'; new = '\n'.join(out)
if not made.exists() or made.read_text(encoding='utf8') != new: made.write_text(new, encoding='utf8')
