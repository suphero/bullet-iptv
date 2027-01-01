"""One release for every store. Called by ../release.sh; docs/releasing.md says how. Nothing reaches the public before the question is answered."""
import base64, concurrent.futures, glob, json, os, plistlib, re, subprocess, sys, time, urllib.error, urllib.request, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, 'stores'))
import languages, listing

ID, REPO, OUT = 'com.bulletiptv.app', 'suphero/bullet-iptv', os.path.join(ROOT, 'build', 'release')
APPLE = {  # platform, build command, package, what altool calls it, archive
    'ios': ('IOS', 'phone/run.sh upload ios', 'phone/ios/build/store/Iptv.ipa', 'ios', 'phone/ios/build/store/Iptv.xcarchive'),
    'mac': ('MAC_OS', 'phone/run.sh upload mac', 'phone/macos/build/store/BulletIPTV.pkg', 'macos', 'phone/macos/build/store/BulletIPTV.xcarchive'),
    'tvos': ('TV_OS', 'appletv/run.sh upload', 'appletv/build/store/BulletTV.ipa', 'appletvos', 'appletv/build/store.xcarchive'),
}
GOOGLE = {  # first version code, build command, package. Phone and TV share one listing, so their numbers never meet.
    'android': (1000, 'phone/run.sh bundle android', 'phone/android/app/build/outputs/bundle/release/app-release.aab'),
    'tv': (2000, 'box/run.sh bundle', 'box/app/build/outputs/bundle/release/app-release.aab'),
}
APPS = [*APPLE, *GOOGLE]
SUITES = [  # those in one line follow each other: they share Blood's store
    ['blood check', 'blood test phoneapp --all-reaching --timeout 5', 'blood test core --timeout 5', 'blood test tvlist', 'appletv/test.sh'],
    ['core/native/test.sh'], ['phone/native/test.sh'], ['cd box && ./utest.sh'], ['python3 stores/release_test.py'],
]
VERSIONED = ['VERSION', 'phone/app/words.blood']  # tools/words.py writes the version into the second
EDITABLE = {'PREPARE_FOR_SUBMISSION', 'DEVELOPER_REJECTED', 'REJECTED', 'METADATA_REJECTED', 'INVALID_BINARY'}
OUTSIDE = {'READY_FOR_SALE', 'REPLACED_WITH_NEW_VERSION', 'REMOVED_FROM_SALE', 'DEVELOPER_REMOVED_FROM_SALE'}


class Stop(Exception):
    """Said to the person, without a trace."""


def b64(b): return base64.urlsafe_b64encode(b).rstrip(b'=')


def call(method, url, token, body=None, kind='application/json', wait=120):
    data = body if body is None or isinstance(body, (bytes, bytearray)) else json.dumps(body).encode()
    q = urllib.request.Request(url, data=data, method=method, headers={'Authorization': 'Bearer ' + token, 'Content-Type': kind})
    try:
        with urllib.request.urlopen(q, timeout=wait) as a: b = a.read()
    except urllib.error.HTTPError as e:
        raise Stop(f'{method} {url.split("?")[0]} -> {e.code}\n{e.read().decode(errors="replace")[:1500]}')
    return json.loads(b) if b else {}


# ---- Apple
class Apple:
    base = 'https://api.appstoreconnect.apple.com/v1/'

    def __init__(self): self.made = 0; self._app = None

    def token(self):
        if time.time() - self.made > 600:
            from cryptography.hazmat.primitives import hashes, serialization
            from cryptography.hazmat.primitives.asymmetric import ec, utils
            key = serialization.load_pem_private_key(open(os.path.expanduser(env('ASC_KEY')), 'rb').read(), None); now = int(time.time())
            t = b64(json.dumps({'alg': 'ES256', 'kid': env('ASC_KID'), 'typ': 'JWT'}).encode()) + b'.' + b64(json.dumps({'iss': env('ASC_ISS'), 'iat': now, 'exp': now + 900, 'aud': 'appstoreconnect-v1'}).encode())
            r, s = utils.decode_dss_signature(key.sign(t, ec.ECDSA(hashes.SHA256())))
            self._token = (t + b'.' + b64(r.to_bytes(32, 'big') + s.to_bytes(32, 'big'))).decode(); self.made = time.time()
        return self._token

    def __call__(self, method, path, body=None): return call(method, self.base + path, self.token(), body)

    def app(self):
        if not self._app: self._app = self('GET', f'apps?filter[bundleId]={ID}')['data'][0]['id']
        return self._app

    def versions(self, platform):
        d = self('GET', f'apps/{self.app()}/appStoreVersions?filter[platform]={platform}&limit=50')['data']
        return [(v['id'], v['attributes']['versionString'], v['attributes']['appStoreState']) for v in d]

    def highest(self):
        d = self('GET', f'builds?filter[app]={self.app()}&sort=-uploadedDate&limit=200')['data']
        return max([int(b['attributes']['version']) for b in d if b['attributes']['version'].isdigit()], default=0)

    def build(self, platform, version, number):
        d = self('GET', f'builds?filter[app]={self.app()}&filter[version]={number}&filter[preReleaseVersion.version]={version}&filter[preReleaseVersion.platform]={platform}')['data']
        return (d[0]['id'], d[0]['attributes']['processingState']) if d else (None, 'NOT THERE YET')


def apple_stand(versions, version):
    """What can be done with `version`: ('new', None), ('edit', id), ('sent', id) or ('busy', why)."""
    for i, name, state in versions:
        if name == version and state in OUTSIDE: return 'busy', f'{version} is already in the store'
        if name == version and state not in EDITABLE: return 'sent', i
    for i, name, state in versions:
        if state not in EDITABLE | OUTSIDE: return 'busy', f'{name} is {state.lower().replace("_", " ")}; Apple takes no other version until that ends'
    for i, name, state in versions:
        if state in EDITABLE: return 'edit', i
    return 'new', None


def apple_news(version, app, locale):
    """What is new, in the language of that store page. A page without a text of its own stops the release: it must not show another language's."""
    if locale.split('-')[0] in ('en', 'tr'): return listing.news(version, [app], locale[:2])
    text = languages.MORE.get(locale, {}).get('news', {}).get(version) if app == 'ios' else None
    if not text: raise Stop(f'{app}: the store page in {locale} has no news for {version}; see stores/languages.py')
    return text


def news_complete(version, apps):
    lack = languages.missing(version) if 'ios' in apps else []
    if lack: raise Stop(f'stores/languages.py has no news for {version} in: ' + ' '.join(lack))


def apple_prepare(api, app, version, number, sleep=time.sleep):
    """The version, its notes and its build, ready to be sent. Gives its id, or None if it was sent before."""
    platform = APPLE[app][0]; versions = api.versions(platform); how, i = apple_stand(versions, version)
    if how == 'busy': raise Stop(f'{app}: {i}')
    if how == 'sent': return None
    for n in range(121):
        build, state = api.build(platform, version, number)
        if state == 'VALID': break
        if state in ('FAILED', 'INVALID'): raise Stop(f'{app}: Apple calls build {number} {state.lower()}; its e-mail says why')
        if n == 120: raise Stop(f'{app}: build {number} is still being processed after an hour; later: ./release.sh submit {version}')
        if not n % 10: print(f'  {app}: waiting for Apple to process build {number}', flush=True)
        sleep(30)
    if how == 'new':
        i = api('POST', 'appStoreVersions', {'data': {'type': 'appStoreVersions', 'attributes': {'platform': platform, 'versionString': version, 'releaseType': 'AFTER_APPROVAL'}, 'relationships': {'app': {'data': {'type': 'apps', 'id': api.app()}}}}})['data']['id']
    else: api('PATCH', f'appStoreVersions/{i}', {'data': {'type': 'appStoreVersions', 'id': i, 'attributes': {'versionString': version, 'releaseType': 'AFTER_APPROVAL'}}})
    if any(state in OUTSIDE for _, _, state in versions):  # an app that was never out has no "what's new"
        pages = api('GET', f'appStoreVersions/{i}/appStoreVersionLocalizations')['data']
        for l, text in [(l, apple_news(version, app, l['attributes']['locale'])) for l in pages]:  # all texts first, then the first change
            api('PATCH', f'appStoreVersionLocalizations/{l["id"]}', {'data': {'type': 'appStoreVersionLocalizations', 'id': l['id'], 'attributes': {'whatsNew': text}}})
    api('PATCH', f'appStoreVersions/{i}/relationships/build', {'data': {'type': 'builds', 'id': build}})
    return i


def apple_send(api, app, i):
    platform = APPLE[app][0]
    old = api('GET', f'reviewSubmissions?filter[app]={api.app()}&filter[platform]={platform}&filter[state]=READY_FOR_REVIEW')['data']
    s = old[0]['id'] if old else api('POST', 'reviewSubmissions', {'data': {'type': 'reviewSubmissions', 'attributes': {'platform': platform}, 'relationships': {'app': {'data': {'type': 'apps', 'id': api.app()}}}}})['data']['id']
    if not old or not api('GET', f'reviewSubmissions/{s}/items')['data']:
        api('POST', 'reviewSubmissionItems', {'data': {'type': 'reviewSubmissionItems', 'relationships': {'reviewSubmission': {'data': {'type': 'reviewSubmissions', 'id': s}}, 'appStoreVersion': {'data': {'type': 'appStoreVersions', 'id': i}}}}})
    api('PATCH', f'reviewSubmissions/{s}', {'data': {'type': 'reviewSubmissions', 'id': s, 'attributes': {'submitted': True}}})


# ---- Google
class Google:
    base = 'https://androidpublisher.googleapis.com/'

    def __init__(self): self.made = 0

    def token(self):
        if time.time() - self.made > 1800:
            from cryptography.hazmat.primitives import hashes, serialization
            from cryptography.hazmat.primitives.asymmetric import padding
            k = json.load(open(os.path.expanduser(env('PLAY_SERVICE')))); now = int(time.time())
            t = b64(b'{"alg":"RS256","typ":"JWT"}') + b'.' + b64(json.dumps({'iss': k['client_email'], 'scope': 'https://www.googleapis.com/auth/androidpublisher', 'aud': k['token_uri'], 'iat': now, 'exp': now + 3600}).encode())
            t += b'.' + b64(serialization.load_pem_private_key(k['private_key'].encode(), None).sign(t, padding.PKCS1v15(), hashes.SHA256()))
            q = urllib.request.Request(k['token_uri'], data=b'grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=' + t)
            try: self._token = json.load(urllib.request.urlopen(q, timeout=60))['access_token']
            except urllib.error.HTTPError as e: raise Stop(f'Google does not take the key in PLAY_SERVICE: {e.code}')
            self.made = time.time()
        return self._token

    def __call__(self, method, path, body=None): return call(method, f'{self.base}androidpublisher/v3/applications/{ID}/{path}', self.token(), body)

    def upload(self, edit, file):
        return call('POST', f'{self.base}upload/androidpublisher/v3/applications/{ID}/edits/{edit}/bundles?uploadType=media', self.token(), open(file, 'rb').read(), 'application/octet-stream', 900)['versionCode']


class Edit:
    """Google keeps changes in an edit: all of it counts at the commit, or none."""
    def __init__(self, api, keep): self.api, self.keep = api, keep
    def __enter__(self): self.id = self.api('POST', 'edits', {})['id']; return self.id
    def __exit__(self, kind, *_):
        if self.keep and not kind: self.api('POST', f'edits/{self.id}:commit')
        else:
            try: self.api('DELETE', f'edits/{self.id}')
            except Stop: pass  # Google drops it by itself


def google_highest(api):
    with Edit(api, False) as e: return max([b['versionCode'] % 1000 for b in api('GET', f'edits/{e}/bundles').get('bundles', [])], default=0)


def google_put(api, edit, track, codes, version):
    """Puts these builds ({app: code}) on a track. The other app's build that is there now stays: a release names all of its builds."""
    there = {t['track']: t for t in api('GET', f'edits/{edit}/tracks').get('tracks', [])}
    groups = [(track, codes)]
    if 'tv:' + track in there: groups = [(track, {a: c for a, c in codes.items() if a != 'tv'}), ('tv:' + track, {a: c for a, c in codes.items() if a == 'tv'})]
    for name, mine in groups:
        if not mine: continue
        now = [int(c) for r in there.get(name, {}).get('releases', []) if r.get('status') == 'completed' for c in r.get('versionCodes', [])]
        kept = [c for c in now if c // 1000 not in {m // 1000 for m in mine.values()}]
        notes = [{'language': l, 'text': listing.news(version, list(mine), l[:2])} for l in ('en-US', 'tr-TR')]
        api('PUT', f'edits/{edit}/tracks/{name}', {'track': name, 'releases': [{'name': version, 'status': 'completed', 'versionCodes': [str(c) for c in sorted(kept + list(mine.values()))], 'releaseNotes': notes}]})


# ---- this Mac
def env(name):
    v = os.environ.get(name)
    if not v: raise Stop(f'{name} is missing in phone/store.env; see docs/releasing.md')
    return v


def git(*a): return subprocess.run(['git', *a], cwd=ROOT, check=True, capture_output=True, text=True).stdout.strip()


def run(name, command, more={}):
    """One command with its log in build/release; what went wrong is shown from its end."""
    began = time.time(); log = os.path.join(OUT, re.sub(r'\W+', '-', name).strip('-') + '.log')
    with open(log, 'w') as f: bad = subprocess.run(['bash', '-c', command], cwd=ROOT, env={**os.environ, **more}, stdin=subprocess.DEVNULL, stdout=f, stderr=subprocess.STDOUT).returncode
    print(f'  {"FAILED" if bad else "ok"}  {name}  ({time.time() - began:.0f} s)', flush=True)
    if bad: raise Stop(f'{name} failed; {log} ends with:\n' + ''.join(open(log, errors='replace').readlines()[-15:]))


def lanes(all_):
    """Lines side by side, the steps of each after one another; every line is let finish before the first fault is told."""
    def line(steps):
        for s in steps: run(*s)
    with concurrent.futures.ThreadPoolExecutor(len(all_)) as p: done = [p.submit(line, s) for s in all_]
    for d in done: d.result()


def make(apps, version, number):
    more = {'BULLET_VERSION': version, 'BUILD': str(number), 'DRY': '1'}  # DRY: the Apple scripts stop before the upload
    for a in apps:
        f = os.path.join(ROOT, (APPLE if a in APPLE else GOOGLE)[a][2])
        if os.path.exists(f): os.remove(f)  # an old package must not pass for a new one
    run('texts', 'python3 -I tools/words.py', more)
    lanes([l for l in ([(f'package {a}', side[a][1], more) for a in side if a in apps] for side in (APPLE, GOOGLE)) if l])
    for a in apps: look(a, version, number)


def look(app, version, number):
    """Is the package what it should be: id, version, number, and signed for the store?"""
    if app in APPLE:
        f = os.path.join(ROOT, APPLE[app][2]); p = plistlib.load(open(os.path.join(ROOT, APPLE[app][4], 'Info.plist'), 'rb'))['ApplicationProperties']
        said = (p['CFBundleIdentifier'], p['CFBundleShortVersionString'], p['CFBundleVersion']); wanted = (ID, version, str(number))
        if not os.path.exists(f) or said != wanted: raise Stop(f'{app}: the package says {said}, not {wanted}')
    else:
        f = os.path.join(ROOT, GOOGLE[app][2]); z = zipfile.ZipFile(f); m = z.read('base/manifest/AndroidManifest.xml'); code = GOOGLE[app][0] + number
        for w in ID, version, str(code):
            if w.encode() not in m: raise Stop(f'{app}: the package does not say {w}')
        if not [n for n in z.namelist() if re.match(r'META-INF/.*\.(RSA|EC)$', n)]: raise Stop(f'{app}: the package is not signed; PLAY_KEYSTORE in phone/store.env?')
    print(f'  {app}: {os.path.relpath(f, ROOT)}  {os.path.getsize(f) / 1e6:.1f} MB', flush=True)


def restore(texts):
    for f, text in texts.items():
        with open(os.path.join(ROOT, f), 'w', encoding='utf8') as out: out.write(text)


def note(version, **more):
    f = os.path.join(OUT, version + '.json'); s = json.load(open(f)) if os.path.exists(f) else {}
    if more: s.update(more); json.dump(s, open(f, 'w'), indent=1)
    return s


def stand(apps, version, apple):
    """Prints how each store stands; gives what is in the way."""
    ways = []
    for a in apps:
        if a in APPLE:
            v = apple.versions(APPLE[a][0]); how, why = apple_stand(v, version)
            print(f'  {a}: ' + (', '.join(f'{n} {s.lower().replace("_", " ")}' for _, n, s in v[:3]) or 'nothing yet'))
            if how == 'busy': ways.append(f'{a}: {why}')
            if how == 'sent': ways.append(f'{a}: {version} was already sent')
        elif not os.environ.get('PLAY_SERVICE'): print(f'  {a}: unknown'); ways.append(f'{a}: PLAY_SERVICE is missing in phone/store.env')
    return ways


# ---- the steps
def check(version, apps, apple, google):
    lanes([[('test ' + c, c) for c in l] for l in SUITES])
    number = 1 + max(apple.highest(), google_highest(google) if os.environ.get('PLAY_SERVICE') else 0)
    if number > 999: raise Stop('build numbers above 999 would make the phone and the TV meet at Google')
    print(f'Packages, build {number}'); make(apps, version, number)
    return number


def upload(version, apps, number, google):
    for a in apps:
        if a in APPLE: run(f'upload {a}', f'API_PRIVATE_KEYS_DIR="$(dirname "$ASC_KEY")" xcrun altool --upload-app -f {APPLE[a][2]} -t {APPLE[a][3]} --apiKey "$ASC_KID" --apiIssuer "$ASC_ISS"')
    codes = {a: GOOGLE[a][0] + number for a in apps if a in GOOGLE}
    if codes:
        with Edit(google, True) as e:
            for a in codes: google.upload(e, os.path.join(ROOT, GOOGLE[a][2]))
            google_put(google, e, 'internal', codes, version)
        print('  Google Play: on the internal test track')


def submit(version, apple, google):
    s = note(version)
    if not s.get('uploaded'): raise Stop(f'{version} was not uploaded from this Mac; first: ./release.sh {version}')
    apps, number = s['apps'], s['build']
    ready = {a: apple_prepare(apple, a, version, number) for a in apps if a in APPLE}
    codes = {a: GOOGLE[a][0] + number for a in apps if a in GOOGLE and not s.get('google')}
    print(f'\nReady: {version}, build {number}')
    for a in apps: print(f'\n{a}\n{listing.news(version, [a], "en")}')
    print('\nThe stores publish it by themselves once they approve it.')
    if not sys.stdin.isatty(): raise Stop(f'Nothing was sent for review. In a terminal: ./release.sh submit {version}')
    if input(f'Send all of this for review? Type {version}: ').strip() != version: raise Stop(f'Nothing was sent for review. Later: ./release.sh submit {version}')
    for a, i in ready.items():
        if i: apple_send(apple, a, i); print(f'  {a}: sent for review')
    if codes:
        with Edit(google, True) as e: google_put(google, e, 'production', codes, version)
        note(version, google=True); print('  Google Play: sent for review')
    tag = 'v' + version
    if tag not in git('tag').split(): git('tag', '-a', tag, s['commit'], '-m', 'Bullet IPTV ' + version)
    git('push', 'origin', 'main', tag)
    if subprocess.run(['gh', 'release', 'view', tag, '-R', REPO], cwd=ROOT, capture_output=True).returncode == 0: return  # another app came out with this version before
    subprocess.run(['gh', 'release', 'create', tag, '-R', REPO, '--title', 'Bullet IPTV ' + version, '--notes', listing.news(version, APPS, 'en')], cwd=ROOT, check=True)


def main(words):
    os.makedirs(OUT, exist_ok=True); what = words.pop(0) if words and words[0] in ('check', 'status', 'submit') else 'release'
    only = words[words.index('--only') + 1:] if '--only' in words else APPS; words = words[:words.index('--only')] if '--only' in words else words
    version = words[0] if words else open(os.path.join(ROOT, 'VERSION')).read().strip()
    if not re.fullmatch(r'\d+\.\d+\.\d+', version): raise Stop('usage: ./release.sh [check|status|submit] [1.2.3] [--only ios mac tvos android tv]')
    if set(only) - set(APPS): raise Stop('unknown app; there are: ' + ' '.join(APPS))
    apple, google = Apple(), Google(); apps = [a for a in APPS if a in only and listing.news(version, [a], 'en')]
    if what == 'submit': return submit(version, apple, google)
    if not apps: raise Stop(f'stores/listing.py has no news for {version}')
    print(f'Bullet IPTV {version}: ' + ' '.join(apps) + ''.join(f'\n  {a}: nothing new, left out' for a in only if a not in apps)); print('Stores')
    ways = stand(apps, version, apple)
    if ways: print('In the way of a release:\n  ' + '\n  '.join(ways))
    if what == 'status': return
    for f in 'listing', 'languages': subprocess.run([sys.executable, '-I', f'stores/{f}.py'], cwd=ROOT, check=True, stdout=subprocess.DEVNULL)
    news_complete(version, apps)
    kept = {f: open(os.path.join(ROOT, f), encoding='utf8').read() for f in VERSIONED}
    if what == 'check':
        print('Tests')
        try: check(version, apps, apple, google)
        finally: restore(kept)
        print('Checked. Nothing left this Mac.'); return
    if ways: raise Stop('Nothing was done. Wait, or name the apps that can go: --only ...')
    if git('status', '--porcelain') or git('branch', '--show-current') != 'main': raise Stop('a release starts from main with everything committed')
    git('fetch', '-q', 'origin')
    if git('rev-list', '--count', 'main..origin/main') != '0': raise Stop('GitHub has commits that are missing here')
    if kept['VERSION'].strip() != version: restore({'VERSION': version + '\n'})
    try: print('Tests'); number = check(version, apps, apple, google)
    except BaseException: restore(kept); raise
    if git('status', '--porcelain'): git('commit', '-q', '-m', 'Version ' + version, '--', *VERSIONED)
    note(version, build=number, apps=apps, commit=git('rev-parse', 'HEAD'), uploaded=False, google=False)
    print('Upload'); upload(version, apps, number, google); note(version, uploaded=True)
    submit(version, apple, google)


if __name__ == '__main__':
    try: main(sys.argv[1:])
    except Stop as e: sys.exit(f'\n{e}')
    except KeyboardInterrupt: sys.exit('\nstopped')
