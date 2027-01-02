"""The App Store's texts in the other languages, for the iPhone; English and Turkish are in listing.py.
`python3 -I stores/languages.py` checks the lengths Apple allows. The keys are Apple's names for the languages.
`news` needs a text for every iPhone release: the command stops when a language has none."""

MORE = {
'de-DE': dict(
    name='Bullet IPTV', subtitle='Player für deine M3U-Listen',
    keywords='m3u,playlist,player,tv,stream,m3u8,live tv,video,cast,fernbedienung,serien,filme,sender,hls',
    promo='Öffnet Listen mit hunderttausend Einträgen in etwa einer Sekunde und spielt sie hier oder auf deinem TV ab.',
    text='''Bullet IPTV spielt die Liste ab, die du schon hast. Gib die Adresse deiner M3U-Liste ein oder wähle ihre Datei, und deine Sender, Filme und Serien stehen mit ihren Postern in Reihen bereit, wie in einer Videothek.

WICHTIG: Bullet IPTV ist nur ein Player. Die App enthält keine Sender, Filme oder Listen, verkauft keine und hilft nicht, welche zu finden. Du brauchst eine Liste, die du nutzen darfst.

SCHNELL
• Für sehr große Listen gemacht: hunderttausend Einträge öffnen sich in etwa einer Sekunde
• Die Suche findet Sender, Filme und Serien, während du tippst
• Flüssiges Scrollen und Poster, die schnell da sind

BEQUEM
• Live-Sender, Filme und Serien haben jeweils ihren eigenen Platz
• Macht dort weiter, wo du aufgehört hast, und bietet die nächste Folge an
• Deine eigene Favoritenliste und Gruppen, die du ausblenden kannst
• Ton, Untertitel und deren Größe sind wählbar

AUF DEINEM TV
• Schick, was du ansiehst, an einen Chromecast; dein Telefon wird zur Fernbedienung
• Kopple es per Code mit Bullet IPTV auf deinem TV: Liste, Favoriten und Stellen sind dann gemeinsam
• Wenn nichts läuft, zeigt der TV Filme aus deiner Liste

PRIVAT
• Kein Konto, keine Werbung, kein Tracking
• Deine Liste und was du ansiehst bleiben auf deinen eigenen Geräten
• Open Source, unter der GPL

Deutsch, Englisch, Türkisch, Französisch, Spanisch, Italienisch, Niederländisch und Portugiesisch.''',
    news={'1.2.1': '''• Werden keine Geräte gefunden, weil „Lokales Netzwerk“ aus ist, sagt das jetzt die Geräteseite und öffnet die Einstellungen. Ist es an, beginnt die Suche von selbst neu.''',
          '1.2.0': '''• Der Ton läuft weiter, wenn der Bildschirm gesperrt oder eine andere App offen ist, mit Tasten auf dem Sperrbildschirm. In den Einstellungen abschaltbar.
• Jetzt auch auf Deutsch, Französisch, Spanisch, Italienisch, Niederländisch und Portugiesisch. Bis du eine Sprache wählst, gilt die deines Geräts.'''}),

'es-ES': dict(
    name='Bullet IPTV', subtitle='Reproductor para tus listas',
    keywords='m3u,lista,reproductor,tv,stream,m3u8,tv en directo,video,cast,mando,series,películas,canales,hls',
    promo='Abre listas de cien mil entradas en cerca de un segundo y las reproduce aquí o en tu TV.',
    text='''Bullet IPTV reproduce la lista que ya tienes. Escribe la dirección de tu lista M3U o elige su archivo, y tus canales, películas y series aparecerán con sus carteles, en filas, como en un videoclub.

IMPORTANTE: Bullet IPTV es solo un reproductor. No contiene canales, películas ni listas, no los vende y no ayuda a encontrarlos. Necesitas una lista que tengas derecho a usar.

RÁPIDO
• Hecho para listas muy grandes: cien mil entradas se abren en cerca de un segundo
• La búsqueda encuentra canales, películas y series mientras escribes
• Desplazamiento fluido y carteles que llegan enseguida

CÓMODO
• Los canales en directo, las películas y las series tienen cada uno su sitio
• Continúa donde lo dejaste y propone el siguiente episodio
• Tu propia lista de favoritos y grupos que puedes ocultar
• Elige el audio, los subtítulos y su tamaño

EN TU TV
• Envía lo que ves a un Chromecast; tu teléfono se convierte en el mando
• Enlázalo con Bullet IPTV en tu TV escaneando un código: la lista, los favoritos y los puntos donde te quedaste se comparten
• Cuando no se reproduce nada, la TV muestra películas de tu lista

PRIVADO
• Sin cuenta, sin publicidad, sin seguimiento
• Tu lista y lo que ves se quedan en tus propios dispositivos
• Código abierto, con licencia GPL

Español, inglés, turco, alemán, francés, italiano, neerlandés y portugués.''',
    news={'1.2.1': '''• Si no se encuentran dispositivos porque Red local está desactivada, la página de dispositivos ahora lo dice y abre los ajustes. Al activarla, la búsqueda empieza de nuevo sola.''',
          '1.2.0': '''• El sonido sigue con la pantalla bloqueada o con otra app abierta, con botones en la pantalla de bloqueo. Se desactiva en los ajustes.
• Ahora también en alemán, francés, español, italiano, neerlandés y portugués. Hasta que elijas un idioma, se usa el de tu dispositivo.'''}),

'fr-FR': dict(
    name='Bullet IPTV', subtitle='Lecteur pour vos listes M3U',
    keywords='m3u,playlist,lecteur,tv,stream,m3u8,direct,vidéo,cast,télécommande,séries,films,chaînes,hls',
    promo='Ouvre des listes de cent mille entrées en une seconde environ et les lit ici ou sur votre télé.',
    text='''Bullet IPTV lit la liste que vous avez déjà. Saisissez l’adresse de votre liste M3U ou choisissez son fichier : vos chaînes, films et séries s’affichent avec leurs affiches, en rangées, comme dans un vidéoclub.

IMPORTANT : Bullet IPTV n’est qu’un lecteur. L’app ne contient ni chaînes, ni films, ni listes, n’en vend pas et n’aide pas à en trouver. Il vous faut une liste que vous avez le droit d’utiliser.

RAPIDE
• Conçu pour de très grandes listes : cent mille entrées s’ouvrent en une seconde environ
• La recherche trouve chaînes, films et séries pendant que vous écrivez
• Défilement fluide et affiches vite chargées

CONFORTABLE
• Les chaînes en direct, les films et les séries ont chacun leur place
• Reprend là où vous vous êtes arrêté et propose l’épisode suivant
• Votre propre liste de favoris et des groupes que vous pouvez masquer
• Choix du son, des sous-titres et de leur taille

SUR VOTRE TÉLÉ
• Envoyez ce que vous regardez vers un Chromecast ; votre téléphone devient la télécommande
• Associez-le à Bullet IPTV sur votre télé en scannant un code : liste, favoris et reprises sont partagés
• Quand rien n’est lu, la télé montre des films de votre liste

PRIVÉ
• Pas de compte, pas de publicité, pas de suivi
• Votre liste et ce que vous regardez restent sur vos propres appareils
• Open source, sous licence GPL

Français, anglais, turc, allemand, espagnol, italien, néerlandais et portugais.''',
    news={'1.2.1': '''• Si aucun appareil n’est trouvé parce que Réseau local est désactivé, la page des appareils le dit maintenant et ouvre les réglages. Une fois activé, la recherche reprend d’elle-même.''',
          '1.2.0': '''• Le son continue quand l’écran est verrouillé ou qu’une autre app est ouverte, avec des boutons sur l’écran verrouillé. Se désactive dans les réglages.
• Maintenant aussi en allemand, français, espagnol, italien, néerlandais et portugais. Tant que vous n’avez pas choisi de langue, c’est celle de votre appareil.'''}),

'it': dict(
    name='Bullet IPTV', subtitle='Player veloce per le tue liste',
    keywords='m3u,playlist,lista,tv,stream,m3u8,diretta,video,cast,telecomando,serie,film,canali,hls',
    promo='Apre liste di centomila voci in circa un secondo e le riproduce qui o sulla tua TV.',
    text='''Bullet IPTV riproduce la lista che hai già. Inserisci l’indirizzo della tua lista M3U o scegli il suo file: canali, film e serie appaiono con le locandine, in file, come in una videoteca.

IMPORTANTE: Bullet IPTV è solo un player. Non contiene canali, film o liste, non ne vende e non aiuta a trovarne. Ti serve una lista che hai il diritto di usare.

VELOCE
• Fatto per liste molto grandi: centomila voci si aprono in circa un secondo
• La ricerca trova canali, film e serie mentre scrivi
• Scorrimento fluido e locandine che arrivano subito

COMODO
• Canali in diretta, film e serie hanno ciascuno il proprio posto
• Riprende da dove ti eri fermato e propone il prossimo episodio
• La tua lista di preferiti e gruppi che puoi nascondere
• Scegli audio, sottotitoli e la loro dimensione

SULLA TUA TV
• Invia ciò che guardi a un Chromecast; il telefono diventa il telecomando
• Abbinalo a Bullet IPTV sulla TV scansionando un codice: lista, preferiti e punti di ripresa sono condivisi
• Quando non c’è nulla in riproduzione, la TV mostra film della tua lista

PRIVATO
• Nessun account, nessuna pubblicità, nessun tracciamento
• La tua lista e ciò che guardi restano sui tuoi dispositivi
• Open source, con licenza GPL

Italiano, inglese, turco, tedesco, francese, spagnolo, olandese e portoghese.''',
    news={'1.2.1': '''• Se non si trovano dispositivi perché Rete locale è disattivata, la pagina dei dispositivi ora lo dice e apre le impostazioni. Una volta attivata, la ricerca riparte da sola.''',
          '1.2.0': '''• L’audio continua con lo schermo bloccato o con un’altra app aperta, con i pulsanti sulla schermata di blocco. Si disattiva nelle impostazioni.
• Ora anche in tedesco, francese, spagnolo, italiano, olandese e portoghese. Finché non scegli una lingua, vale quella del dispositivo.'''}),

'nl-NL': dict(
    name='Bullet IPTV', subtitle='Snelle speler voor je lijsten',
    keywords='m3u,playlist,speler,tv,stream,m3u8,live tv,video,cast,afstandsbediening,series,films,zenders,hls',
    promo='Opent lijsten met honderdduizend items in ongeveer een seconde en speelt ze hier of op je tv af.',
    text='''Bullet IPTV speelt de lijst af die je al hebt. Voer het adres van je M3U-lijst in of kies het bestand, en je zenders, films en series staan met hun posters in rijen klaar, zoals in een videotheek.

BELANGRIJK: Bullet IPTV is alleen een speler. De app bevat geen zenders, films of lijsten, verkoopt ze niet en helpt niet om ze te vinden. Je hebt een lijst nodig die je mag gebruiken.

SNEL
• Gemaakt voor heel grote lijsten: honderdduizend items openen in ongeveer een seconde
• Zoeken vindt zenders, films en series terwijl je typt
• Soepel scrollen en posters die er snel zijn

COMFORTABEL
• Live zenders, films en series hebben elk hun eigen plek
• Gaat verder waar je was gebleven en biedt de volgende aflevering aan
• Je eigen lijst met favorieten en groepen die je kunt verbergen
• Kies het geluid, de ondertiteling en hoe groot die is

OP JE TV
• Stuur wat je kijkt naar een Chromecast; je telefoon wordt de afstandsbediening
• Koppel met Bullet IPTV op je tv door een code te scannen: lijst, favorieten en kijkposities worden gedeeld
• Als er niets speelt, toont de tv films uit je lijst

PRIVÉ
• Geen account, geen reclame, geen tracking
• Je lijst en wat je kijkt blijven op je eigen apparaten
• Open source, onder de GPL

Nederlands, Engels, Turks, Duits, Frans, Spaans, Italiaans en Portugees.''',
    news={'1.2.1': '''• Worden er geen apparaten gevonden omdat Lokaal netwerk uit staat, dan zegt de apparatenpagina dat nu en opent ze de instellingen. Staat het aan, dan begint het zoeken vanzelf opnieuw.''',
          '1.2.0': '''• Het geluid gaat door als het scherm vergrendeld is of een andere app open is, met knoppen op het toegangsscherm. Uit te zetten in de instellingen.
• Nu ook in het Duits, Frans, Spaans, Italiaans, Nederlands en Portugees. Tot je een taal kiest, geldt die van je apparaat.'''}),

'pt-BR': dict(
    name='Bullet IPTV', subtitle='Player rápido para suas listas',
    keywords='m3u,playlist,lista,tv,stream,m3u8,ao vivo,vídeo,cast,controle,séries,filmes,canais,hls',
    promo='Abre listas com cem mil itens em cerca de um segundo e reproduz aqui ou na sua TV.',
    text='''O Bullet IPTV reproduz a lista que você já tem. Digite o endereço da sua lista M3U ou escolha o arquivo, e seus canais, filmes e séries aparecem com os pôsteres, em fileiras, como em uma locadora.

IMPORTANTE: o Bullet IPTV é apenas um player. Ele não contém canais, filmes nem listas, não os vende e não ajuda a encontrá-los. Você precisa de uma lista que tenha o direito de usar.

RÁPIDO
• Feito para listas muito grandes: cem mil itens abrem em cerca de um segundo
• A busca encontra canais, filmes e séries enquanto você digita
• Rolagem suave e pôsteres que chegam logo

CONFORTÁVEL
• Canais ao vivo, filmes e séries têm cada um o seu lugar
• Continua de onde você parou e oferece o próximo episódio
• Sua própria lista de favoritos e grupos que você pode ocultar
• Escolha o áudio, as legendas e o tamanho delas

NA SUA TV
• Envie o que você assiste para um Chromecast; o celular vira o controle
• Pareie com o Bullet IPTV na sua TV escaneando um código: lista, favoritos e pontos de parada são compartilhados
• Quando nada está tocando, a TV mostra filmes da sua lista

PRIVADO
• Sem conta, sem anúncios, sem rastreamento
• Sua lista e o que você assiste ficam nos seus próprios aparelhos
• Código aberto, sob a licença GPL

Português, inglês, turco, alemão, francês, espanhol, italiano e holandês.''',
    news={'1.2.1': '''• Se nenhum aparelho é encontrado porque Rede Local está desativada, a página de aparelhos agora avisa e abre os ajustes. Depois de ativada, a busca recomeça sozinha.''',
          '1.2.0': '''• O som continua com a tela bloqueada ou com outro app aberto, com botões na tela de bloqueio. Dá para desativar nos ajustes.
• Agora também em alemão, francês, espanhol, italiano, holandês e português. Até você escolher um idioma, vale o do seu aparelho.'''}),
}

def missing(version):
    """The languages without a text about what is new in this version."""
    return [l for l, d in MORE.items() if not d['news'].get(version, '').strip()]

if __name__ == '__main__':
    bad = 0
    for l, d in MORE.items():
        for k, most in dict(name=30, subtitle=30, keywords=100, promo=170, text=4000).items():
            n = len(d[k]); bad += n > most; print(l, k, n, 'of', most, '' if n <= most else 'TOO LONG')
        for v, t in d['news'].items(): n = len(t); bad += n > 4000; print(l, 'news', v, n, 'of', 4000)
    raise SystemExit(bad)
