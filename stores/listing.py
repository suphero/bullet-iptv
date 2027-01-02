"""What the stores say about the app, in one place. `python3 -I stores/listing.py` checks the lengths they allow."""

URL = 'https://github.com/suphero/bullet-iptv'
DEMO = 'https://raw.githubusercontent.com/suphero/bullet-iptv/main/demo/demo.m3u'

EN = dict(
    name='Bullet IPTV', subtitle='Fast player for your own lists',
    short='A fast, calm player for your own M3U lists, on your phone, tablet and TV.',
    keywords='m3u,playlist,player,tv,stream,m3u8,live tv,video,cast,remote,series,films,hls',
    promo='Opens lists with a hundred thousand entries in about a second, and plays them here or on your TV.',
    text='''Bullet IPTV plays the list you already have. Enter the address of your M3U list or choose its file, and your channels, films and series are laid out like a video shop: with posters, in rows, ready to browse.

IMPORTANT: Bullet IPTV is only a player. It contains no channels, films or lists, sells none, and does not help to find any. You need a list you have the right to use.

FAST
• Built for very large lists: a hundred thousand entries open in about a second
• Search finds channels, films and series while you type
• Smooth scrolling, posters that arrive before you do

COMFORTABLE
• Live channels, films and series each have their own place
• Goes on where you stopped, and offers the next episode
• Your own list of favourites, and groups you can hide
• Choose sound and subtitles, and how large the subtitles are

ON YOUR TV
• Send what you watch to a Chromecast; your phone becomes the remote control
• Pair with Bullet IPTV on your TV by scanning a code: list, favourites and places are shared
• While nothing plays, the TV shows films from your list

PRIVATE
• No account, no advertising, no tracking
• Your list and what you watch stay on your own devices
• Open source, under the GPL

English, Turkish, German, French, Spanish, Italian, Dutch and Portuguese.''',
    news='First version.')

TR = dict(
    name='Bullet IPTV', subtitle='Listelerin için hızlı oynatıcı',
    short='Kendi M3U listelerin için hızlı ve sade oynatıcı: telefon, tablet ve TV.',
    keywords='m3u,liste,oynatıcı,tv,yayın,m3u8,canlı tv,video,kumanda,dizi,film,hls,player',
    promo='Yüz bin kayıtlık listeyi yaklaşık bir saniyede açar, burada ya da televizyonunda oynatır.',
    text='''Bullet IPTV, elindeki listeyi oynatır. M3U listenin adresini yaz ya da dosyasını seç; kanalların, filmlerin ve dizilerin afişleriyle, sıra sıra karşına gelsin.

ÖNEMLİ: Bullet IPTV yalnızca bir oynatıcıdır. İçinde kanal, film ya da liste yoktur, bunları satmaz ve bulmana yardım etmez. Kullanma hakkın olan bir listen olmalı.

HIZLI
• Çok büyük listeler için yapıldı: yüz bin kayıt yaklaşık bir saniyede açılır
• Sen yazarken kanalları, filmleri ve dizileri bulur
• Akıcı kaydırma, hızla gelen afişler

RAHAT
• Canlı kanallar, filmler ve diziler ayrı yerlerde
• Kaldığın yerden devam eder, sonraki bölümü önerir
• Kendi favori listen ve gizleyebildiğin gruplar
• Ses, altyazı ve altyazı boyutu seçimi

TELEVİZYONUNDA
• İzlediğini Chromecast'e gönder, telefonun kumanda olsun
• TV'ndeki Bullet IPTV ile kod okutarak eşleş: liste, favoriler ve kaldığın yerler ortak olur
• Bir şey oynamıyorken TV'de listendeki filmler görünür

GİZLİ
• Hesap yok, reklam yok, takip yok
• Listen ve izlediklerin kendi cihazlarında kalır
• Açık kaynak, GPL lisanslı

Türkçe, İngilizce, Almanca, Fransızca, İspanyolca, İtalyanca, Felemenkçe ve Portekizce.''',
    news='İlk sürüm.')

REVIEW = f'''Bullet IPTV is a player for M3U lists that people bring themselves. It contains no channels, films or lists, has no account, and offers no purchases.

To try it, please use our demo list. It holds open films of the Blender Foundation (Creative Commons Attribution, credits: {URL}/tree/main/demo) and two public test streams:
{DEMO}

1. On the first screen choose "Enter the list address" and enter the address above.
2. Open any poster and press Play.

Optional, only with the devices at hand: the device button at the upper right sends films to a Chromecast on the same network, or pairs with our app for TV boxes by scanning the code on the TV. Nothing else needs them.

Local network: used to find those devices. Camera: used only to scan that code. Background audio: while a film is sent from the phone to the TV, the phone goes on feeding the TV when its screen is locked; what plays on the phone itself goes on with its sound.

The app does not record, save or convert streams into files. Source code: {URL}'''

# The Apple TV app is another one: it works alone, by its own remote.
ATV_EN = dict(
    keywords='m3u,playlist,player,stream,m3u8,live tv,video,series,films,hls,channels,remote',
    promo='Opens lists with a hundred thousand entries in about a second, on your Apple TV.',
    text='''Bullet IPTV plays the list you already have. Enter the address of your M3U list once, and your channels, films and series are laid out like a video shop: with posters, in rows, ready to browse with the Siri Remote.

IMPORTANT: Bullet IPTV is only a player. It contains no channels, films or lists, sells none, and does not help to find any. You need a list you have the right to use.

FAST
• Built for very large lists: a hundred thousand entries open in about a second
• Search finds channels, films and series while you type
• The list is refreshed by itself, as often as you like

COMFORTABLE
• Live channels, films and series each have their own place
• Goes on where you stopped, and offers the next episode
• Your own list of favourites, and groups you can hide
• Choose sound and subtitles, and how large the subtitles are

MADE FOR THE REMOTE
• Change channels by pressing up and down
• Jump by pressing left and right, or hold to go far
• Paste the address of your list from a nearby iPhone

PRIVATE
• No account, no advertising, no tracking
• The address is kept encrypted, and what you watch stays on your Apple TV
• Open source, under the GPL

English, Turkish, German, French, Spanish, Italian, Dutch and Portuguese.''')

ATV_TR = dict(
    keywords='m3u,liste,oynatıcı,yayın,m3u8,canlı tv,video,kumanda,dizi,film,hls,player,kanal',
    promo='Yüz bin kayıtlık listeyi Apple TV\'nde yaklaşık bir saniyede açar.',
    text='''Bullet IPTV, elindeki listeyi oynatır. M3U listenin adresini bir kez yaz; kanalların, filmlerin ve dizilerin afişleriyle, sıra sıra karşına gelsin. Hepsi Siri Remote ile gezilir.

ÖNEMLİ: Bullet IPTV yalnızca bir oynatıcıdır. İçinde kanal, film ya da liste yoktur, bunları satmaz ve bulmana yardım etmez. Kullanma hakkın olan bir listen olmalı.

HIZLI
• Çok büyük listeler için yapıldı: yüz bin kayıt yaklaşık bir saniyede açılır
• Sen yazarken kanalları, filmleri ve dizileri bulur
• Liste, seçtiğin aralıklarla kendiliğinden yenilenir

RAHAT
• Canlı kanallar, filmler ve diziler ayrı yerlerde
• Kaldığın yerden devam eder, sonraki bölümü önerir
• Kendi favori listen ve gizleyebildiğin gruplar
• Ses, altyazı ve altyazı boyutu seçimi

KUMANDAYA GÖRE
• Yukarı ve aşağı basarak kanal değiştir
• Sola ve sağa basarak atla, uzağa gitmek için basılı tut
• Listenin adresini yakındaki iPhone'undan yapıştır

GİZLİ
• Hesap yok, reklam yok, takip yok
• Adres şifreli saklanır, izlediklerin Apple TV'nde kalır
• Açık kaynak, GPL lisanslı

Türkçe, İngilizce, Almanca, Fransızca, İspanyolca, İtalyanca, Felemenkçe ve Portekizce.''')

ATV_REVIEW = f'''Bullet IPTV is a player for M3U lists that people bring themselves. It contains no channels, films or lists, has no account, and offers no purchases.

To try it, please use our demo list. It holds open films of the Blender Foundation (Creative Commons Attribution, credits: {URL}/tree/main/demo) and two public test streams:
{DEMO}

1. On the first screen press "Add your channel list" and enter the address above. With an iPhone nearby it can be pasted there.
2. Open any poster and press Play. The films come from archive.org, so the first picture may take some seconds.
3. While a film plays: left and right jump, the middle button pauses, up opens sound and subtitles, back leaves the film.

The app does not record, save or convert streams into files. Source code: {URL}'''

MAC_EN = dict(
    keywords='m3u,playlist,player,stream,m3u8,live tv,video,series,films,hls,cast,channels',
    promo='Opens lists with a hundred thousand entries in about a second, on your Mac.',
    text=EN['text'].replace('• Smooth scrolling, posters that arrive before you do', '• Smooth scrolling, and everything within reach of the keyboard')
        .replace('• Send what you watch to a Chromecast; your phone becomes the remote control\n• Pair with Bullet IPTV on your TV by scanning a code: list, favourites and places are shared', '• Send what you watch to a Chromecast; your Mac becomes the remote control\n• Pair with Bullet IPTV on your TV through your phone: list, favourites and places are shared'))
MAC_TR = dict(
    keywords='m3u,liste,oynatıcı,yayın,m3u8,canlı tv,video,dizi,film,hls,player,kanal',
    promo='Yüz bin kayıtlık listeyi Mac\'inde yaklaşık bir saniyede açar.',
    text=TR['text'].replace('• Akıcı kaydırma, hızla gelen afişler', '• Akıcı kaydırma, klavyeyle tam kullanım')
        .replace('telefonun kumanda olsun\n• TV\'ndeki Bullet IPTV ile kod okutarak eşleş:', 'Mac\'in kumanda olsun\n• TV\'ndeki Bullet IPTV ile telefonun üzerinden eşleş:'))

MAC_REVIEW = f'''Bullet IPTV is a player for M3U lists that people bring themselves. It contains no channels, films or lists, has no account, and offers no purchases.

To try it, please use our demo list. It holds open films of the Blender Foundation (Creative Commons Attribution, credits: {URL}/tree/main/demo) and two public test streams:
{DEMO}

1. On the first screen choose "Enter the list address" and enter the address above.
2. Open any poster and press Play. The films come from archive.org, so the first picture may take some seconds.

Why the sandbox rights are needed. Outgoing connections: the list, the posters and the streams. Incoming connections: while a film is sent to a Chromecast, the Chromecast reads it from the Mac. Files chosen by the user, read only: a list can also be opened from a file.

The app does not record, save or convert streams into files. Source code: {URL}'''

# What is new, line by line, each with the apps it is true for: ios, mac, tvos, android (phone and tablet), tv (Android TV).
# An app without a line has nothing new and is left out of the release. The key is the version in the file VERSION.
NEWS = {
    '1.2.1': [
        ('ios',
         'When no devices are found because Local Network is off, the devices page now says so and opens the settings. Once it is on, the search starts again by itself.',
         'Yerel Ağ izni kapalı olduğu için cihazlar bulunamıyorsa, cihazlar sayfası artık bunu söyler ve ayarları açar. İzin verilince arama kendiliğinden yeniden başlar.'),
    ],
    '1.2.0': [
        ('ios android',
         'The sound goes on when the screen is locked or another app is open, with buttons on the lock screen. The settings turn it off.',
         'Ekran kilitlenince ya da başka uygulamaya geçince ses devam eder, kilit ekranında tuşları çıkar. Ayarlardan kapatılır.'),
        ('ios mac tvos android tv',
         'Now also in German, French, Spanish, Italian, Dutch and Portuguese. Until you choose one, the app uses your device\'s language.',
         'Artık Almanca, Fransızca, İspanyolca, İtalyanca, Felemenkçe ve Portekizce de var. Dil seçmediysen uygulama cihazının dilinde açılır.'),
        ('tvos tv',
         'After three hours without a key the TV asks whether anybody still watches, and stops when nobody answers. The settings change the hours or turn it off.',
         'Üç saat hiçbir tuşa basılmazsa TV hâlâ izleyen var mı diye sorar, cevap gelmezse durur. Süre ayarlardan değişir ya da kapatılır.'),
        ('tv',
         'Notices on many TVs that the TV was turned off, and frees the connection.',
         'Birçok TV\'de televizyonun kapatıldığını fark eder ve bağlantıyı boşa çıkarır.'),
    ],
    '1.1.0': [
        ('ios mac tvos',
         'Programme guide: what is on now and next, and a guide by time. It comes from the guide your list names or from an address you enter.',
         'Yayın akışı: şimdi ve sırada ne var, ayrıca saat saat rehber. Listenin gösterdiği ya da senin girdiğin adresten gelir.'),
        ('ios mac tvos',
         'Watch a programme that is over, on channels whose provider keeps their past.',
         'Sağlayıcının geçmişini sakladığı kanallarda biten bir programı sonradan izle.'),
        ('ios mac tvos',
         'Up to five lists, and sign-in with a server, a user name and a password.',
         'Beş listeye kadar ekleme; sunucu, kullanıcı adı ve parolayla giriş.'),
        ('ios',
         'Swipe sideways to change tabs, and from the left edge to go back.',
         'Sekmeler arasında yana kaydırarak geç, sol kenardan kaydırarak geri dön.'),
        ('ios',
         'A sleep timer: 30, 60 or 90 minutes.',
         'Uyku zamanlayıcısı: 30, 60 ya da 90 dakika.'),
        ('ios mac',
         'A PIN for hidden groups, and a backup of your favorites and places in a file.',
         'Gizli gruplar için PIN; favorilerin ve kaldığın yerler için dosyaya yedek.'),
        ('tvos',
         'A PIN for hidden groups.',
         'Gizli gruplar için PIN.'),
        ('ios mac tvos',
         'Series: episodes with their pictures, the oldest or the newest first.',
         'Diziler: bölümler resimleriyle, en eski ya da en yeni bölüm başta.'),
        ('ios mac android',
         'Send films and channels to Samsung TVs too, with sound and subtitles to choose. No app is needed on the TV.',
         'Film ve kanalları artık Samsung TV\'lere de gönderebilirsin; ses ve altyazıyı seçersin. TV\'ye uygulama kurmak gerekmez.'),
        ('ios mac android',
         'On a Chromecast, subtitles stand where the film wants them, for example at the top.',
         'Chromecast\'te altyazılar filmin istediği yerde durur, örneğin ekranın üstünde.'),
        ('android',
         'On an upright screen, subtitles stay on the picture and have the right size.',
         'Dik ekranda altyazılar görüntünün üstünde ve doğru boyutta.'),
        ('ios android tv',
         'A film that arrives slowly is no longer closed with the message that its format is unknown.',
         'Yavaş gelen bir film artık "biçim tanınmıyor" denerek kapatılmıyor.'),
    ],
}

def news(version, apps, lang):
    """The lines for any of these apps, as the stores show them; empty: nothing new."""
    return '\n'.join('• ' + (en if lang == 'en' else tr) for who, en, tr in NEWS.get(version, []) if set(who.split()) & set(apps))

if __name__ == '__main__':
    bad = 0
    for l, d in (('en', EN), ('tr', TR)):
        for k, most in dict(name=30, subtitle=30, short=80, keywords=100, promo=170, text=4000, news=500).items():
            n = len(d[k]); bad += n > most
            print(l, k, n, 'of', most, '' if n <= most else 'TOO LONG')
    for l, d in (('atv en', ATV_EN), ('atv tr', ATV_TR), ('mac en', MAC_EN), ('mac tr', MAC_TR)):
        for k, most in dict(keywords=100, promo=170, text=4000).items():
            n = len(d[k]); bad += n > most
            print(l, k, n, 'of', most, '' if n <= most else 'TOO LONG')
    for v in NEWS:
        for l in 'en', 'tr': # Google Play allows 500, and phone and TV may share one text there
            n = len(news(v, ['android', 'tv'], l)); bad += n > 500; print('news', v, l, n, 'of', 500, '' if n <= 500 else 'TOO LONG')
    for r in REVIEW, ATV_REVIEW, MAC_REVIEW: print('review', len(r), 'of 4000'); bad += len(r) > 4000
    raise SystemExit(bad)
