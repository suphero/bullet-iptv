"""The release command against made-up stores. `python3 stores/release_test.py`; needs no key and no network."""
import contextlib, io, os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import languages, listing, release as r

listing.NEWS['9.9.9'] = [('ios android', 'New here.', 'Burada yeni.'), ('tv', 'New on TV.', 'TV yeni.')]
for d in languages.MORE.values(): d['news']['9.9.9'] = d['name'] + ' ' + d['subtitle']


class FakeApple:
    def __init__(self, versions, builds=('VALID',), open_=(), more=()): self.v, self.b, self.open, self.did, self.more = versions, list(builds), list(open_), [], more
    def app(self): return 'APP'
    def versions(self, platform): return self.v
    def build(self, platform, version, number): return 'B', self.b.pop(0) if len(self.b) > 1 else self.b[0]
    def __call__(self, method, path, body=None):
        if method != 'GET': self.did.append((method, path, body)); return {'data': {'id': 'NEW'}}
        if path.endswith('Localizations'): return {'data': [{'id': 'E', 'attributes': {'locale': 'en-US'}}, {'id': 'T', 'attributes': {'locale': 'tr'}}] + [{'id': l, 'attributes': {'locale': l}} for l in self.more]}
        return {'data': self.open if path.startswith('reviewSubmissions?') else []}
    def done(self): return [f'{m} {p}' for m, p, _ in self.did]


class FakeGoogle:
    def __init__(self, tracks, refuse=False): self.t, self.did, self.refuse = tracks, [], refuse
    def __call__(self, method, path, body=None):
        self.did.append((method, path, body))
        if self.refuse and method == 'PUT': raise r.Stop('no')
        return {'id': 'X', 'tracks': self.t, 'bundles': [{'versionCode': 1003}, {'versionCode': 2007}]}
    def put(self): return {p.split('/')[-1]: b['releases'][0] for m, p, b in self.did if m == 'PUT'}


def stops(f, *words):
    try:
        with contextlib.redirect_stdout(io.StringIO()): f()
    except r.Stop as e: assert all(w in str(e) for w in words), e; return
    assert False, 'did not stop'


OUT, WAITS, NO = ('1', '1.0', 'READY_FOR_SALE'), ('1', '1.0', 'WAITING_FOR_REVIEW'), ('1', '1.0', 'REJECTED')
quiet = lambda n: None

def what_apple_allows():
    s = r.apple_stand
    assert s([], '9.9.9') == ('new', None) and s([OUT], '9.9.9') == ('new', None) and s([NO], '9.9.9') == ('edit', '1')
    assert s([WAITS], '9.9.9')[0] == 'busy' and s([OUT], '1.0')[0] == 'busy' and s([('2', '9.9.9', 'IN_REVIEW'), OUT], '9.9.9') == ('sent', '2')
    assert s([('2', '9.9.9', 'PENDING_DEVELOPER_RELEASE'), OUT], '10.0.0')[0] == 'busy' and s([('2', '9.9.9', 'A_NEW_STATE')], '10.0.0')[0] == 'busy'

def a_new_version_gets_notes_and_build():
    a = FakeApple([OUT], ['NOT THERE YET', 'PROCESSING', 'VALID'])
    with contextlib.redirect_stdout(io.StringIO()): assert r.apple_prepare(a, 'ios', '9.9.9', 12, quiet) == 'NEW'
    assert a.done() == ['POST appStoreVersions', 'PATCH appStoreVersionLocalizations/E', 'PATCH appStoreVersionLocalizations/T', 'PATCH appStoreVersions/NEW/relationships/build']
    assert a.did[0][2]['data']['attributes'] == {'platform': 'IOS', 'versionString': '9.9.9', 'releaseType': 'AFTER_APPROVAL'}
    assert [b['data']['attributes']['whatsNew'] for _, p, b in a.did if 'Local' in p] == ['• New here.', '• Burada yeni.']

def a_refused_first_version_is_used_again_without_notes():
    a = FakeApple([NO]); assert r.apple_prepare(a, 'ios', '9.9.9', 12, quiet) == '1'
    assert a.done() == ['PATCH appStoreVersions/1', 'PATCH appStoreVersions/1/relationships/build']

def nothing_is_changed_when_it_cannot_go():
    for versions, builds, word in ([WAITS], ['VALID'], 'waiting for review'), ([OUT], ['INVALID'], 'invalid'), ([OUT], ['PROCESSING'], 'submit 9.9.9'):
        a = FakeApple(versions, builds); stops(lambda: r.apple_prepare(a, 'ios', '9.9.9', 12, quiet), word); assert not a.did
    a = FakeApple([('2', '9.9.9', 'WAITING_FOR_REVIEW'), OUT]); assert r.apple_prepare(a, 'ios', '9.9.9', 12, quiet) is None and not a.did

def sending_to_apple():
    a = FakeApple([]); r.apple_send(a, 'mac', 'V'); assert a.done() == ['POST reviewSubmissions', 'POST reviewSubmissionItems', 'PATCH reviewSubmissions/NEW']
    assert a.did[2][2]['data']['attributes'] == {'submitted': True}
    a = FakeApple([], open_=[{'id': 'S'}]); r.apple_send(a, 'mac', 'V'); assert a.done()[-1] == 'PATCH reviewSubmissions/S' and 'POST reviewSubmissions' not in a.done()

def google_keeps_the_other_apps_build():
    now = [{'track': 'production', 'releases': [{'status': 'completed', 'versionCodes': ['1003', '2003']}]}]
    g = FakeGoogle(now); r.google_put(g, 'X', 'production', {'android': 1012}, '9.9.9'); p = g.put()['production']
    assert p['versionCodes'] == ['1012', '2003'] and p['status'] == 'completed' and p['releaseNotes'] == [{'language': 'en-US', 'text': '• New here.'}, {'language': 'tr-TR', 'text': '• Burada yeni.'}]
    g = FakeGoogle(now); r.google_put(g, 'X', 'production', {'android': 1012, 'tv': 2012}, '9.9.9'); assert g.put()['production']['versionCodes'] == ['1012', '2012']

def google_with_a_track_of_its_own_for_tv():
    g = FakeGoogle([{'track': 'production', 'releases': []}, {'track': 'tv:production', 'releases': []}])
    r.google_put(g, 'X', 'production', {'android': 1012, 'tv': 2012}, '9.9.9'); p = g.put()
    assert p['production']['versionCodes'] == ['1012'] and p['tv:production']['versionCodes'] == ['2012'] and p['tv:production']['releaseNotes'][0]['text'] == '• New on TV.'

def an_edit_counts_only_when_all_went_well():
    def put(g, keep):
        with r.Edit(g, keep) as e: r.google_put(g, e, 'internal', {'tv': 2012}, '9.9.9')
    g = FakeGoogle([]); put(g, True); assert g.did[-1][:2] == ('POST', 'edits/X:commit')
    g = FakeGoogle([], refuse=True); stops(lambda: put(g, True), 'no'); assert g.did[-1][:2] == ('DELETE', 'edits/X')
    g = FakeGoogle([]); assert r.google_highest(g) == 7 and g.did[-1][:2] == ('DELETE', 'edits/X')

def without_an_answer_nothing_is_sent():
    a, g, was = FakeApple([OUT]), FakeGoogle([]), (r.note, sys.stdin)
    r.note = lambda v, **k: {'uploaded': True, 'apps': ['ios', 'android'], 'build': 12, 'commit': 'c'}
    try:
        class Typed(io.StringIO):
            def isatty(self): return True
        for sys.stdin in io.StringIO('9.9.9\n'), Typed('yes\n'), Typed('\n'):
            stops(lambda: r.submit('9.9.9', a, g), 'Nothing was sent'); assert not [d for d in a.done() if 'review' in d] and not g.did
        r.note = lambda v, **k: {}; stops(lambda: r.submit('9.9.9', a, g), 'was not uploaded')
    finally: r.note, sys.stdin = was

def every_store_page_gets_the_news_in_its_own_language():
    a = FakeApple([OUT], more=languages.MORE); r.apple_prepare(a, 'ios', '9.9.9', 12, quiet)
    said = {p.split('/')[1]: b['data']['attributes']['whatsNew'] for m, p, b in a.did if p.startswith('appStoreVersionLocalizations/')}
    assert said == {'E': '• New here.', 'T': '• Burada yeni.', **{l: d['news']['9.9.9'] for l, d in languages.MORE.items()}}

def a_page_without_its_own_text_gets_no_other_language():
    for app, more in ('ios', ['ja']), ('mac', ['de-DE']):  # no such language; and these texts are the iPhone's
        a = FakeApple([OUT], more=more); stops(lambda: r.apple_prepare(a, app, '9.9.9', 12, quiet), app, more[0], '9.9.9')
        assert not [d for d in a.done() if 'Localizations/' in d]

def a_language_without_news_is_found_before_anything_is_built():
    assert languages.missing('9.9.9') == [] and languages.missing('8.8.8') == list(languages.MORE)
    was = languages.MORE['it']['news'].pop('9.9.9')
    try: assert languages.missing('9.9.9') == ['it']; stops(lambda: r.news_complete('9.9.9', ['ios', 'mac']), 'it', '9.9.9'); r.news_complete('9.9.9', ['mac', 'tv'])
    finally: languages.MORE['it']['news']['9.9.9'] = was
    r.news_complete('9.9.9', ['ios'])

def every_news_line_names_apps_there_are():
    for v, lines in listing.NEWS.items():
        assert re.fullmatch(r'\d+\.\d+\.\d+', v)
        for who, en, tr in lines: assert who and en and tr and not set(who.split()) - set(r.APPS), (v, who)

tests = [f for n, f in list(globals().items()) if callable(f) and getattr(f, '__module__', '') == '__main__' and not isinstance(f, type) and n not in ('stops', 'quiet')]
for t in tests: t()
print(f'release: {len(tests)} ok')
