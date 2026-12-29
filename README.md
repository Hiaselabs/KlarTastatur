# KlarTastatur

Eine dunkle, schlichte Android-Tastatur für Deutsch und Englisch. Sie bringt Tippen, Wischen, Diktieren, Emojis, GIFs und die Zwischenablage zusammen. Die Maße orientieren sich an einer kompakt eingestellten Gboard, das Aussehen ist eigen: Petrol-Schwarz mit türkisem Akzent.

## Was sie kann

**Tippen**
- **Bairisch:** „i hob“, „des is ned“, „griaß di“, „pfiat di“ und über 40.000 bairische Wörter werden nicht als Fehler markiert, vorgeschlagen und bei der Treffhilfe mitgerechnet (abschaltbar). Hochdeutsch und Englisch gehen weiterhin.
- **Deutsch und Englisch gleichzeitig:** Die Tastatur erkennt an den letzten Wörtern, in welcher Sprache du schreibst, und schlägt passend vor.
- **Wortvorhersagen auf dem Handy, ohne Internet:** 115.000 Wörter und Wortfolgen aus rund 4 Millionen Sätzen. Nach „Vielen“ kommt „Dank“, nach „how are“ kommt „you“. Großschreibung und ß stimmen im Zusammenhang („Guten Morgen“, „beim Essen“, „WhatsApp“). Die Tastatur lernt deine eigenen Wörter dazu.
- **Unsichtbare Treffhilfe (wie beim iPhone):** Buchstaben, die als nächstes wahrscheinlich sind, haben eine größere Trefferfläche. Die Tasten sehen gleich aus, und die Mitte einer Taste trifft immer diese Taste. Die Stärke ist per Regler einstellbar.
- **Leertaste in der Treffhilfe:** Ist das getippte Wort fertig („ich“), reicht die Leertaste etwas in die Buchstabenreihe darüber.
- **Treffhilfe sichtbar machen (Debug):** schattiert auf der Tastatur, welche Tasten gerade größer sind, und zeigt die letzten Berührungen. Die Treffhilfe lenkt nur noch zu wahrscheinlicheren Tasten um, nie in den Lücken zwischen den Reihen.
- **Wischen zum Schreiben:** Finger über die Buchstaben ziehen. ⌫ löscht das ganze gewischte Wort.
- **Autokorrektur wählbar:** Standardmäßig aus, dann werden Tippfehler nur rot markiert und oben Korrekturen angeboten. In den Einstellungen gibt es drei Stufen (vorsichtig, normal, stark), dazu zwei Schalter für große Hauptwörter und die Wörter davor. ⌫ macht eine Ersetzung rückgängig.
- **Layouts:** QWERTZ (Umlaute per langem Druck auf a, o, u, s), QWERTZ mit Ä Ö Ü, QWERTY. Eine eigene ß-Taste und die Zahlenreihe sind zuschaltbar.

**Emojis, GIFs und Sticker**
- **Text zu Emoji, ohne Internet:** Passende Emojis erscheinen in der Vorschlagsleiste, auch für Wendungen („Gute Nacht“ → 😴, „Alles Gute zum Geburtstag“ → 🎂), gebeugte und zusammengesetzte Wörter („gefeiert“ → 🥳, „Lieblingspizza“ → 🍕) und Smileys aus Zeichen („:)“ → 🙂). Standardmäßig ersetzt das Emoji das Wort („Geige“ → 🎻, abschaltbar), bei Wendungen bleibt der Text stehen. Die Tastatur merkt sich, welches Emoji du nach einem Wort benutzt. Langer Druck auf das Emoji lässt dich im Einzelfall wählen: „Geige 🎻“, nur „🎻“ oder mehr passende Emojis.
- **Alle Emojis** in den Gruppen und der Reihenfolge von Gboard. Suche auf Deutsch und Englisch, Hauttöne per langem Druck (die Wahl wird gemerkt). Emojis, die das Handy nicht darstellen kann, werden ausgeblendet.
- **Animierte Emojis:** Die 60 beliebtesten stecken in der App, bewegen sich schon in der Übersicht und werden ohne Internet als GIF gesendet. Weitere werden nach Zustimmung geladen.
- **GIFs ohne Konto und ohne Schlüssel:** Standard ist Wikimedia Commons, eine offene Quelle mit frei lizenzierten GIFs (Tiere, Tanzen, alte Filme, kaum Memes). Filme, Memes und Trends gibt es zum Einschalten: KLIPY (wenn die App mit dem Repository-Secret `KLIPY_KEY` gebaut wurde) oder GIPHY mit eigenem kostenlosem Schlüssel, jeweils mit Hinweis, was der Dienst bekommt. Geladen wird erst nach Zustimmung.
- **Suche mit deutschen Wörtern:** Emojis finden sich auch über Alltagswörter („Trüffel“, „Semmel“, „Schwammerl“), mit Tippfehlern und in zusammengesetzten Wörtern. Die Treffer stehen schon beim Tippen über der Tastatur.
- **Codes aus SMS:** Kommt ein Bestätigungscode, bietet die Leiste ihn im passenden Feld an. Die App hat keine SMS-Berechtigung: Android zeigt die eine Nachricht, erst nach Zustimmung wird der Code eingetragen (braucht Google-Play-Dienste, abschaltbar).
- **Sticker:** eigene Sticker aus der Galerie und Emoji-Sticker. Eigene Sticker und die eingebauten animierten Emojis lassen sich in den Einstellungen in die Galerie speichern (Ordner „KlarTastatur“).

**Werkzeugleiste** (bei leerem Feld sichtbar, sonst über das K-Zeichen oben links)
- **Zwischenablage:** Verlauf mit Anheften. Passwörter werden nicht gespeichert.
- **Frisch Kopiertes einfügen (wie bei Gboard):** Was du in den letzten 3 Minuten kopiert hast, steht oben in der Leiste – auch wenn du denselben Text noch einmal kopierst oder die Tastatur beim Kopieren gar nicht offen war (sie nimmt den Kopierzeitpunkt vom System, Altes erscheint nicht als neu). Kopierte Passwörter erscheinen nur verdeckt als „🔒 ••••••••“ und werden nie gespeichert. Kopierte Bilder lassen sich als Bild einfügen, wo die App das kann.
- **Textbearbeitung:** Cursor-Pfeile, Auswählen, Kopieren, Einfügen, Ausschneiden, Rückgängig.
- **Einhandmodus:** schmale Tastatur links oder rechts.
- **Größe ändern:** ziehen ändert die Größe, die Tastatur bleibt dabei unten. Der untere Griff hebt sie ein kleines Stück vom Rand an.

**Meine Daten & Autofill**
- **Meine Daten:** E-Mail-Adressen, Telefonnummer, Name und Anschrift in den Einstellungen eintragen. Die Tastatur erkennt, was ein Feld erwartet (E-Mail, Telefon, Vorname, PLZ, Ort, Straße …), und bietet es oben in der Leiste an – antippen, fertig.
- **E-Mail nach dem @:** Auch in normalem Text ergänzt „sepp@g“ zu „sepp@gmail.com“ (eigene Adressen und Domains zuerst). Erwähnungen wie „@Max“ bleiben in Ruhe.
- **Getippte E-Mail-Adressen merken:** Was du in ein E-Mail-Feld tippst, wird gemerkt (abschaltbar, nicht im Inkognito-Modus). Langer Druck auf den Vorschlag vergisst ihn wieder.
- **Passwörter, Adressen und Karten vom Handy (ab Android 11):** Wie bei Gboard zeigt die Leiste die Vorschläge des Autofill-Dienstes (Google, Bitwarden, 1Password …). Die Tastatur sieht diese Daten nicht – der Dienst füllt selbst aus. Zahlungsdaten speichert die Tastatur deshalb bewusst nicht selbst.
- **Knopf für den Passwort-Manager:** In Passwortfeldern stehen „Ausfüllen“ und „… öffnen“ mit dem Symbol des installierten Managers (Bitwarden, 1Password, Proton Pass, KeePass …), in E-Mail-Feldern und bei der Zwischenablage nur das Symbol. In den Einstellungen lässt er sich mit einem Tipp als Autofill-Dienst wählen.

**Diktieren**
- 🎤 antippen und sprechen. Die Aufnahme endet von selbst, wenn du fertig bist.
- **Reihenfolge:** 1. mit Internet Groq (wenn eingeschaltet), 2. ohne Internet auf dem Handy, 3. sonst die Spracherkennung des Handys. Ob Internet da ist, prüft die Tastatur selbst.
- **Auf dem Handy (offline, privat):** whisper.cpp mit Modellen, die einmal geladen werden: „Schnell“ (60 MB), „Genau“ (190 MB) und freiwillig „Sehr genau“ (Whisper large-v3-turbo, 574 MB – am besten bei Geräuschen und Dialekt, aber auf dem Handy etwa 10–25 Sekunden). Mit „Erst schnell, dann genau“ (standardmäßig an) steht der Text sofort da und wird danach mit dem genauesten vorhandenen Modell verbessert. Die Aufnahme verlässt das Handy nicht.
- **Sichtbarer Fortschritt beim Verbessern:** Der Text, der gleich ersetzt wird, ist farbig markiert. Die Leiste füllt sich wie ein Ladebalken und zeigt Prozent und Restzeit (die Tastatur lernt, wie schnell dein Handy rechnet). Weitertippen geht jederzeit: Der Ladebalken wandert dann als dünne Linie an den oberen Rand, und die Verbesserung wird trotzdem eingesetzt, solange du den diktierten Text selbst nicht änderst. Diktierst du neu, bevor die Verbesserung fertig ist, bleibt dort der schnelle Text, damit das neue Diktat sofort kommt. ✕ behält den schnellen Text, danach gibt es kurz „Rückgängig“.
- **⚡ Online beschleunigen (optional, standardmäßig aus):** In den Einstellungen bei Groq einschaltbar. Dann steht schon beim Sprechen, beim Erkennen und beim Verbessern ein Knopf „⚡ Online“ in der Leiste. Nur wenn du ihn antippst, geht diese eine Aufnahme an Groq; was zuerst fertig ist, gewinnt.
- **Online mit Groq (optional):** Whisper large-v3 mit kostenlosem Schlüssel, per Schalter „Groq benutzen, wenn Internet da ist“.
- Gesprochene Satzzeichen („Komma“, „Fragezeichen“, „neue Zeile“) werden umgewandelt.

**Rechtschreibung (ohne Internet)**
- Die Tastatur kennt rund 500.000 gültige Wortformen.
- **Rot unterkringelt:** unbekanntes Wort (Tippfehler?). **Blau:** das Wort gibt es, aber hier gehört es anders geschrieben, meist groß („das auto“ → „Auto“, „Das unterkringeln funktioniert“ → „Unterkringeln“). Die Verbesserung steht oben in der Leiste, daneben bei Bedarf ein passendes Emoji.
- Setzt du den Cursor später hinter ein Wort, wird es erneut geprüft.
- **Fehler weiter vorne im Text** stehen links in der Leiste rot unterkringelt, auch wenn du schon weitergetippt hast – antippen zeigt Verbesserungen, lange drücken lässt das Wort in diesem Feld stehen. Das hilft vor allem in Apps, die selbst nichts markieren.
- Die Markierung im Text selbst zeigen nur Apps, die das unterstützen (blau ab Android 12). In der Leiste ist sie immer zu sehen.
- Die App bringt außerdem eine Rechtschreibprüfung für das ganze Handy mit, die in den Systemeinstellungen ausgewählt wird.
- **Vorschläge auch im Browser:** auch in Feldern, in denen Webseiten Vorschläge abschalten (außer Passwort, E-Mail, Adresse).

**Tippgefühl**
- Unterschiedliche Vibration für Buchstaben, Sondertasten, langes Drücken, Cursor-Schritte, Bestätigungen und Fehler. Die Stärke ist per Regler einstellbar.
- Leertaste lange halten macht die Tastatur zum Tastfeld: Finger bewegen verschiebt den Cursor in alle Richtungen.

**Bedienung**
- Auf der Leertaste wischen bewegt den Cursor.
- 🔍 im Emoji-Bereich: Treffer erscheinen schon beim Tippen in der Leiste.
- Auf ⌫ nach links wischen löscht ganze Wörter.
- Zweimal Leertaste setzt einen Punkt, zweimal ⇧ schaltet die Feststelltaste ein.

## Datenschutz

- Alles, was du tippst, bleibt auf dem Handy. Wortvorschläge, Rechtschreibung, Wischen und das Offline-Diktat arbeiten ohne Internet.
- Eigene Schlüssel (Groq, GIPHY) liegen verschlüsselt auf dem Handy (Android Keystore). „Alles Persönliche löschen“ in den Einstellungen entfernt Wörter, Zwischenablage, „Meine Daten“ und Schlüssel auf einmal.
- Ins Internet geht die App nur, wenn du es auslöst: Modell-Download (huggingface.co), Groq-Diktat (eingeschaltet oder einzeln über ⚡ Online), GIF-Suche und animierte Emojis (jeweils abschaltbar bzw. erst nach Zustimmung). Ohne Offline-Modell und ohne Groq übernimmt die Spracherkennung des Handys, die je nach Gerät das Internet nutzt. Gelernte Wörter gehen dabei nie mit, sie helfen nur der Erkennung auf dem Handy. Dazu kommt die Update-Prüfung: beim Öffnen der Einstellungen eine Anfrage an GitHub, ohne Daten aus der App.
- **Getippter Text verlässt das Handy nicht.** Einzige Ausnahme ist das Wort, das du selbst in die GIF- oder Sticker-Suche eingibst. Es geht an die GIF-Quelle (Wikimedia Commons, KLIPY oder GIPHY), und erst, wenn du dem einmal zugestimmt hast (in den Einstellungen widerrufbar).
- **In Passwort- und Inkognito-Feldern ist die Tastatur ganz offline:** kein Groq, keine Spracherkennung des Handys, keine GIFs, Trends oder nachgeladenen Emojis. Diktieren geht dort nur mit Offline-Modell.
- In Passwortfeldern und im Inkognito-Modus wird nichts gelernt. Kopiertes wird nach einer Stunde gelöscht, Passwörter gar nicht gespeichert.
- „Meine Daten“ liegen nur im privaten Speicher der App. Autofill-Vorschläge (Passwörter, Karten) zeigt die Tastatur nur an, ohne die Daten selbst zu sehen.
- Gelernte Wörter und Zwischenablage lassen sich in den Einstellungen löschen. Cloud-Backups der App-Daten sind abgeschaltet.

## Gemessene Qualität

Die Tests messen an Sätzen, die nicht in den Trainingsdaten waren (`./gradlew testDebugUnitTest`):

| | ohne Wortfolgen | mit Wortfolgen |
|---|---|---|
| Deutsch: nächstes Wort unter den 3 Vorschlägen | 6,6 % | 25,8 % |
| Deutsch: eingesparte Tastendrücke | 18,7 % | 29,9 % |
| Englisch: nächstes Wort unter den 3 Vorschlägen | 10,0 % | 35,5 % |
| Englisch: eingesparte Tastendrücke | 17,5 % | 33,8 % |

Treffhilfe bei simuliertem ungenauem Tippen: 6,5 % falsche Tasten ohne, 2,6 % bei Stärke 50 %, 1,9 % bei Stärke 100 %.

## Installieren

1. Auf dem Handy die neueste APK herunterladen: **[Releases → Latest](https://github.com/Hiaselabs/KlarTastatur/releases/latest) → `KlarTastatur.apk`**. Jeder Push auf main baut automatisch eine neue Version `1.1.<Build-Nummer>` (GitHub Actions).
2. Die APK öffnen. Wenn Android fragt, die Installation aus dieser Quelle erlauben.
3. Die App „KlarTastatur“ öffnen und den drei Schritten folgen: Tastatur aktivieren, auswählen, Mikrofon erlauben.
4. Optional: Für die genauere Spracherkennung auf [console.groq.com/keys](https://console.groq.com/keys) einen kostenlosen Schlüssel erstellen und kopieren. Zurück in der App wird der kopierte Schlüssel automatisch übernommen.

**Updates in der App:** Beim Öffnen der Einstellungen fragt die App GitHub nach der neuesten Version und zeigt „Version X ist da“ mit „Jetzt aktualisieren“ und „Im Browser laden“. Vor dem Installieren prüft sie App, Version und Signatur.

## Selbst bauen und testen

```
./gradlew assembleRelease        # APK: app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest      # alle Tests
```

Die Tests bedienen die echte Tastatur ohne Handy (Robolectric): Sie tippen Tasten an, prüfen den Text im Textfeld und rendern Bilder nach `app/build/screenshots/`.

Die Wortdaten in `app/src/main/assets/` entstehen mit den Skripten in `tools/`:
1. `build_wordlist.py` erzeugt `words.tsv` (Wort, Häufigkeit Deutsch, Häufigkeit Englisch).
2. `build_ngrams.py` erzeugt `ngrams.tsv` (deutsche Wortfolgen) und korrigiert Schreibweisen.
3. `build_ngrams_en.py` erzeugt `ngrams_en.tsv` (englische Wortfolgen).
4. `build_bairisch.py` erzeugt `bairisch.tsv` und `ngrams_bar.tsv` aus `tools/bairisch_basis.txt` und der bairischen Wikipedia.
5. `build_emoji.py` erzeugt `emoji.tsv` und `emoji_words.tsv`.
6. `build_spell.py` erzeugt `valid.bloom` (gültige Wortformen) und `grammar_de.tsv` (Verbformen).

Das Offline-Diktat wird aus `app/src/main/cpp/` gebaut und braucht NDK 28.2.13676358 und CMake 3.22.1.

## Lizenz

Der Programmcode steht unter der [MIT-Lizenz](LICENSE). Sie gilt nicht für die Wortdaten, Emojis und Fremdbibliotheken: Die behalten ihre eigenen Lizenzen, siehe unten. Die deutsche Rechtschreibung stammt aus igerman98 (GPL) und die Worthäufigkeiten sind CC BY-SA. Wer die fertige App mit diesen Daten weitergibt, muss diese Bedingungen einhalten.

## Lizenzen der Wortdaten

- Worthäufigkeiten: [wordfreq](https://github.com/rspeer/wordfreq), Daten unter CC BY-SA 4.0
- Deutsche Rechtschreibung und Großschreibung: igerman98 / hunspell-de-de (GPL-2+)
- Bairisch: eigene Grundliste und Häufigkeiten aus der [bairischen Wikipedia](https://bar.wikipedia.org) (CC BY-SA 4.0)
- Wortfolgen: [Tatoeba](https://tatoeba.org) (CC BY 2.0 FR) und [Mozilla Common Voice](https://github.com/common-voice/common-voice) (CC0)
- Eingebaute animierte Emojis: verkleinert aus Noto Animated Emoji (CC BY 4.0)
- Emojis: Reihenfolge und Gruppen aus [googlefonts/emoji-metadata](https://github.com/googlefonts/emoji-metadata) (Apache 2.0), Suchwörter aus Unicode CLDR (Unicode-Lizenz), animierte Emojis von [Noto Animated Emoji](https://googlefonts.github.io/noto-emoji-animation/) (CC BY 4.0)
- Offline-Diktat: [whisper.cpp](https://github.com/ggml-org/whisper.cpp) (MIT), Modelle von OpenAI Whisper (MIT)
- Englische Rechtschreibung: hunspell-en-us / SCOWL
