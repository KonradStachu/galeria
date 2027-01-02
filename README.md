# Galeryon

Prywatna galeria na Androida z historiami, komiksami, tagami i AI, które działa w całości na telefonie.
Oparta na [Fossify Gallery](https://github.com/FossifyOrg/Gallery) 1.14.3.

- **Nic nie wychodzi z telefonu.** Aplikacja nie ma uprawnienia do internetu, a model AI jest w środku. Tylko duży model do komiksów pobierasz osobno, przeglądarką.
- **AI podpowiada, Ty decydujesz.** Rusza tylko wtedy, gdy je uruchomisz. Samo nie przenosi i nie usuwa zdjęć, a jego tagi czekają na Twoją akceptację.
- **Uczy się na Twoich decyzjach.** Każdy przyjęty i każdy zdjęty tag to lekcja.

<p>
  <img src="graphics/readme/agent.png" width="250" alt="Lista zadań agenta AI">
  <img src="graphics/readme/przejrzyj-tagi.png" width="250" alt="Przeglądanie tagów od AI">
  <img src="graphics/readme/sklad-tagu.png" width="250" alt="Z czego składa się tag">
</p>
<p>
  <img src="graphics/readme/historie.png" width="250" alt="Historie zaproponowane przez AI">
  <img src="graphics/readme/duplikaty.png" width="250" alt="Zdjęcia, które wyglądają tak samo">
  <img src="graphics/readme/dopasuj-foldery.png" width="250" alt="Dopasowanie zdjęć do folderów">
</p>

*Obrazy na zrzutach to pliki testowe.*

## Spis treści

[Instalacja](#instalacja) · [Pierwsze kroki](#pierwsze-kroki) · [Foldery](#foldery) · [Historie](#historie) · [Komiksy](#komiksy) · [Dla Ciebie](#dla-ciebie) · [Tagi](#tagi) · [Składniki tagów](#składniki-tagów) · [Agent AI](#agent-ai) · [Jak uczy się AI](#jak-uczy-się-ai) · [Duplikaty](#duplikaty) · [Kopia danych](#kopia-danych) · [Dla programistów](#dla-programistów)

## Instalacja

1. Pobierz `galeryon.apk` z [najnowszego wydania](../../releases/latest).
2. Otwórz plik na telefonie i pozwól na instalację z tego źródła.
3. Kolejne wersje instaluj na starą. Tagi, historie i ustawienia zostają.

Potrzebny jest Android 8.0 lub nowszy. AI wymaga procesora 64-bitowego.

## Pierwsze kroki

1. Ustaw foldery i ich typy (zdjęcia albo komiksy).
2. Otaguj trochę zdjęć po swojemu. Od 5 zdjęć z danym tagiem AI zaczyna się go uczyć.
3. Otwórz zakładkę AI i naciśnij **Analizuj**. Pierwszy raz może potrwać kilka godzin, ale można to zatrzymać i dokończyć później.
4. Wyniki czekają pod dzwonkiem.

Na dole ekranu są cztery zakładki: foldery, **Dla Ciebie**, **Tagi** i **Agent AI**.

## Foldery

- **Prawdziwe drzewo:** podfoldery leżą w swoim folderze.
- **Własna kolejność**, osobna na każdym poziomie.
- **Okładka folderu** (przytrzymaj folder → ⋮): okładka jednego zbioru lub komiksu, do 4 okładek obok siebie, losowa, losowe zdjęcie z serduszkiem lub z ogniem albo wybrane zdjęcie. Zbiór zdjęć może mieć okładkę wybraną lub jedną z losowych, a komiks zawsze pokazuje pierwszą stronę. Zablokowane foldery nie trafiają na te okładki.
- **Losuj zdjęcia** pokazuje cały folder w losowej kolejności, bez powtórek. Historie są w całości i po kolei.
- **Tagi folderu** mówią AI, co powinno w nim być (zielone), a czego nie może być (czerwone).

| Typ folderu | Do czego służy |
| --- | --- |
| Zbiór Zdjęć | zwykłe zdjęcia |
| Folder Zdjęć | folder, w którym są zbiory zdjęć |
| Komiks | strony jednego komiksu |
| Folder Komiksów | folder, w którym są komiksy |

Typ można zostawić na „Automatycznie”.

## Serduszko i ogień

Serduszko dodaje zdjęcie do **Ulubionych**, a ogień do **Najlepszych**. Ogień daje od razu też serduszko, a zabranie serduszka gasi ogień. Oba foldery tylko zbierają zdjęcia z innych miejsc, pliki nie są kopiowane.

## Historie

Historia to kilka zdjęć, które zawsze idą razem i po kolei.

- Zaznacz zdjęcia w wybranej kolejności i użyj **Połącz w historię**.
- Kolejność zmienisz, przytrzymując i przeciągając zdjęcie, albo ułożysz ją według nazw plików.
- Historia ma jedno serduszko i wspólne miejsce w „Dla Ciebie”, w „Tagach” i w folderze.
- W historii mogą być też GIF-y i filmy.
- AI potrafi samo zaproponować nowe historie i dalsze części tych, które już masz (zobacz [Agent AI](#agent-ai)).

## Komiksy

- Strony przewija się w górę i w dół, można też włączyć automatyczne przewijanie co 10 sekund.
- Filmy, GIF-y i ruchome WebP między stronami są odtwarzane.
- **Kolejność stron:** automatyczna, po nazwach albo po dacie. Automatyczna radzi sobie też z wymieszanymi rozdziałami.
- **Przenieś do komiksów** robi komiks z zaznaczonych zdjęć: przenosi je do nowego folderu i numeruje.
- Komiks ma tagi jako całość. Przytrzymaj go i stuknij ikonkę tagu, także dla kilku komiksów naraz.

## Dla Ciebie

Przewijany zestaw zdjęć, GIF-ów i filmów z całej galerii. Zdjęcia z przyjętym tagiem `ai generated` pojawiają się rzadziej, chyba że mają serduszko. Filmy na ekranie grają same, bez dźwięku. Głośnik w rogu włącza dźwięk, a słychać wtedy film na środku ekranu, aż do ponownego otwarcia galerii, a stuknięcie filmu go powiększa.

Pod zdjęciem widać od razu jego najrzadsze tagi. Stuknięcie tagu pozwala usunąć go z tego zdjęcia, a **+** dodaje nowe.

Zestaw uczy się z serduszek, z „Mniej takich” i z tego, co oglądasz. Zapamiętywanie oglądanych zdjęć można wyłączyć, a historię wyczyścić w menu ⋮ tej zakładki.

## Tagi

Tagi należą do **zawartości pliku**, a nie do jego nazwy czy miejsca. Po przeniesieniu lub zmianie nazwy zdjęcia zostają, a kopie tego samego pliku mają je wspólne.

**Kolory**

| Wygląd | Znaczenie |
| --- | --- |
| pełny | Twój tag |
| pomarańczowy | Twój tag dodany przez AI, czeka na decyzję |
| sama obwódka | nowe słowo od AI, po przyjęciu dołącza do Twoich tagów |

**Przeglądanie.** W zakładce „Tagi” stuknięcie tagu pokazuje tylko takie zdjęcia, drugie je ukrywa, a trzecie odznacza tag. Wyszukiwanie pokazuje też tagi, które mają szukany tag w składzie. Na początku są zdjęcia, filmy i GIF-y z ogniem, potem te z serduszkiem. Wynik jest od razu wylosowany, a ▶ włącza pokaz co 5 sekund.

**Zarządzanie**

- **Oficjalne:** Twoje tagi, osobno *Zwykłe* i *Postacie*. Postacie, które AI zna, trafiają tam same, inne przeniesiesz w menu tagu. Aplikacja zapyta wtedy, czy to któraś ze znanych AI postaci: po wybraniu AI rozpoznaje ją od razu, a jej długa nazwa trafia do zbanowanych jako inna nazwa Twojego tagu. Można zmienić nazwę (zmiana na istniejący tag łączy oba), usunąć tag, zobaczyć jego historię i ustawić składniki.
- **AI:** *Akceptacja* to Twoje tagi dodane przez AI, a *Propozycje* to jego nowe słowa, oba osobno dla zwykłych i postaci. Nowe słowo pokazuje się, także na zdjęciach, dopiero gdy AI znajdzie je na co najmniej 10 zdjęciach. Zdjęcia są ułożone od najpewniejszych.
- **Biblioteka:** słowa, które AI zna od początku. W części *Zbanowane* są wszystkie zbanowane tagi.
- **Składnia** (u góry, obok plusa): po włączeniu widać tylko tagi, które się z czegoś składają. Zakładka *AI* wtedy znika.
- **Historia tagów:** jedna karta na jedno działanie, np. całe uruchomienie AI, z filtrami *Wszystko*, *Moje decyzje* i *AI*. Każdą decyzję można później zmienić albo cofnąć.

**Szybkie tagowanie.** „Nadaj tagi zdjęciom” prowadzi przez folder zdjęcie po zdjęciu i pamięta, gdzie skończyłeś.

**Zbanowane tagi.** AI nie nada już takiego tagu, ale nadal może go używać do rozpoznawania innych. Jeśli słowo znaczy to samo co Twój tag, wybierz przy banowaniu **To samo co mój tag…**. Gdy AI je zobaczy, da Twój tag. Już zbanowane słowo przypiszesz w **Biblioteka → Zbanowane**: stuknij jego nazwę i wpisz swój tag. Krzyżyk zdejmuje bana. Skład zbanowanego tagu zostaje zapisany.

## Składniki tagów

Tag można złożyć z innych: menu tagu → **Z czego się składa**.

| Zapis | Znaczenie |
| --- | --- |
| `armor` | musi być |
| `sword/bow` | wystarczy jeden z nich |
| `-knight` | nie może być |

Skład działa w obie strony:

1. **Rozpoznawanie.** Gdy AI widzi wszystkie składniki, uznaje, że tag pasuje. Liczy się najsłabszy z nich. Działa to też jako warunek: bez składników, a przy `a/b/c` bez żadnego z nich, AI nie da tagu, nawet jeśli nauczyło się go z Twoich zdjęć. Wyjątkiem są postacie, które zna z imienia: cechy wyglądu może być u nich akurat nie widać.
2. **Dodawanie.** Zdjęcie z tym tagiem dostaje też jego składniki. Z grupy „wystarczy jeden” tylko ten, który tam jest. Tagi z minusem nigdy nie są dodawane.

Przykłady:

| Tag | Skład | Co się stanie |
| --- | --- | --- |
| `swordswoman` | `female` + `sword` | Dobrze: potrzebne są oba, a zdjęcie dostanie wszystkie trzy tagi. |
| `ronin` | `samurai` + `-knight` | Dobrze: samuraj, ale nie tam, gdzie AI widzi rycerza. |
| `portret` | `female` | Źle: jedyny składnik jest ogólny, więc tag trafi na każde zdjęcie z kobietą. |

> **Ogólny tag, taki jak `female`, nie może być jedynym składnikiem.** Obok czegoś charakterystycznego pomaga, bo zawęża wynik.

Rodzaj może też pociągać za sobą całość: `elf` może mieć w składzie `fantasy`, nawet jeśli `fantasy` to `elf/goblin/centaur`.

## Agent AI

Pracuje w tle, można wyjść z ekranu. Wynik czeka pod dzwonkiem: u góry *Do przejrzenia* z liczbą tego, co jeszcze czeka na decyzję, niżej *Załatwione*.

**Informacje o AI** (menu ⋮ w galerii i w zakładce Agent AI) pokazują, jak często AI ma rację: ogólnie i dla każdego tagu, o którym zdecydowałeś co najmniej 5 razy. Liczą się propozycje zaakceptowane i wyrzucone, a nie anulowane. Tagi są w trzech grupach: **Dobrze** (co najmniej taka trafność jak ogólna), **Słabo** i **Źle** (poniżej 30%).

**Nowe zdjęcia.** Gdy zbierze się ich 50, pod dzwonkiem pojawi się pytanie, czy je otagować. AI rusza dopiero po stuknięciu **Otaguj**.

**Podobne zdjęcia** (⋮ po zaznaczeniu jednego zdjęcia albo na otwartym zdjęciu) pokazują do 60 najbardziej podobnych z całej galerii, także bez tagów.

Cały wynik wyrzucisz przez **⋮ → Anuluj** po otwarciu powiadomienia. Znika tylko to, co jeszcze czeka na decyzję, a AI nie uczy się z tego, że się pomyliło. Tak samo wyrzucisz jeden tag: otwórz jego zdjęcia i wybierz **⋮ → Anuluj**. Przydaje się, gdy błąd był w składzie tagu: popraw skład i wybierz przy tagu **⋮ → Rozszerz tag**.

| Zadanie | Co robi |
| --- | --- |
| **Analizuj** | Ogląda całą galerię albo wybrany folder, uczy się Twoich tagów i dodaje propozycje. |
| **Przypisz tagi** | Taguje wybrane zdjęcia lub foldery. Proponuje więcej, także mniej pewne tagi, bo łatwiej coś odrzucić niż wpisać. |
| **Rozszerz tag** | Szuka w całej galerii zdjęć pasujących do wybranych tagów. |
| **Przypisz folder** | Podpowiada, gdzie przenieść zdjęcia. |
| **Sprawdź tagi** | Wskazuje tagi, które nie pasują albo których brakuje. |
| **Sprawdź folder** | Wskazuje zdjęcia, które chyba leżą w złym miejscu. |
| **Składniki tagów** | Na podstawie Twoich zdjęć układa, z czego składają się tagi. |
| **Tworzenie historii** | **Nowa historia** łączy zdjęcia, GIF-y i filmy ze wspólną fabułą i przy okazji pokazuje duplikaty. **Rozwinięcie historii** dobiera nowe zdjęcia do historii, które już masz (w zielonej ramce). |

**Komiksy** mają osobnego agenta i zwykłe zadania z tej tabeli całkiem je pomijają. Opis jest niżej.

**Przeglądanie wyników.** Stuknij tagi, które nie pasują, a resztę przyjmij przyciskiem **✓ Reszta pasuje**. Zdjęcie jest gotowe dopiero wtedy, gdy żaden tag nie czeka na decyzję. Wszystko zapisuje się od razu, więc można przerwać i wrócić.

Z filmu AI ogląda kilka klatek, a z komiksu kilka stron. Po powiększeniu widać, które.

## Jak uczy się AI

1. Gotowy model rozpoznaje na zdjęciu tysiące rzeczy i opisuje je liczbami.
2. Dla każdego Twojego tagu z co najmniej 5 zdjęciami aplikacja uczy na telefonie osobną, małą regułę.
3. Tagi, które model zna, działają od razu. Twoje przykłady tylko je poprawiają.
4. Postacie łatwo pomylić, więc przy nich AI musi być pewniejsze niż przy zwykłych tagach. Sam wygląd w składzie (`female`, `fox ears`) nie wystarcza, żeby rozpoznać postać. Własną postać, której AI nie zna, rozpoznaje dopiero po co najmniej 5 Twoich zdjęciach.
5. Przy włączonej opcji **Jedna postać na zdjęcie** (ekran AI) zostaje tylko postać, którą widać najlepiej na całym zdjęciu i w jego środku. Dwie równie wyraźne zostają obie, a w komiksach zostają wszystkie.

| Twoja decyzja | Czego uczy |
| --- | --- |
| zdjęcie tagu | najmocniejsza lekcja, a tag nie wróci na to zdjęcie (poza jedną „drugą szansą”) |
| przyjęcie lub dodanie tagu | przykład, jak ten tag wygląda |
| zatwierdzenie zdjęcia | tagów, których na nim nie ma, naprawdę tam nie ma |
| brak decyzji | niczego |

**Odrzucone** (⋮ przy tagu) pokazuje zdjęcia, na których ten tag został odrzucony, od najbardziej do niego podobnych. **Jednak pasuje** dodaje tag, a **Usuń z odrzuconych** sprawia, że AI może go tam znowu zaproponować.

**Druga szansa.** Po analizie całej galerii kilka odrzuconych zdjęć może wrócić do akceptacji z takim podpisem: najwyżej 2 na tag i 8 naraz, tylko tam, gdzie AI jest bardzo pewna. Każde wraca raz, drugie odrzucenie jest ostateczne. Postaci to nie dotyczy.

**Tag `ai generated`** podpowiada osobny, mały model. Przy rysunkach ludzi myli się rzadko, ale wielu obrazów z generatorów nie zauważa, a fotografie pomija. Z filmów i GIF-ów ogląda kilka klatek. Reszty uczy się z Twoich decyzji, jak przy każdym tagu. Jeśli go nie chcesz, zbanuj go w Bibliotece, wtedy ten model w ogóle się nie uruchomi.

Poprawki zapisują się od razu, a AI korzysta z nich przy następnym uruchomieniu. AI się myli, zwłaszcza przy tagach z małą liczbą przykładów.

**Historie.** Zdjęcia z jednej historii dostają podobne tagi. Gdy tag jest na co najmniej jednej trzeciej jej zdjęć, na pozostałych wystarczy słabszy ślad, żeby AI go zaproponowała. Niepewny tag, który pasowałby tylko do jednego zdjęcia z historii, jest pomijany.

**Tempo.** Przed pierwszą dłuższą pracą AI przez kilka sekund sprawdza, przy jakich ustawieniach ten telefon jest najszybszy, i je zapamiętuje. Wynik widać w „Informacje o AI”. Kilka zdjęć ogląda naraz i kilku tagów uczy się jednocześnie. Na odpowiedzi AI to nie wpływa.

Kilka etykiet modelu, które dotyczą seksualizowania dzieci, jest zablokowanych na stałe: AI ich nie nadaje, nie proponuje i się ich nie uczy.

## Agent od komiksów

Zwykła AI ocenia pojedyncze zdjęcia, a o czym jest komiks, widać dopiero po przeczytaniu. Dlatego **AI → Otaguj komiksy** uruchamia osobny, dużo większy model. Nigdzie indziej się nie włącza.

1. **Pliki.** Model ma 3,3 GB i nie mieści się w aplikacji. Za pierwszym razem ekran poprowadzi przez pobranie dwóch plików przeglądarką. Galeria znajdzie je w folderze Pobrane i sprawdzi, czy są całe. Sama nadal nie łączy się z internetem.
2. **Czytanie.** Model ogląda do 10 stron z całego komiksu i zapisuje po angielsku, o czym jest. Zobaczysz to w komiksie przez **⋮ → Fabuła według AI**. To trwa kilka minut na komiks, więc najlepiej zostawić go na noc na ładowarce. Można przerwać, gotowe komiksy zostają.
3. **Tagi.** O każdy tag fabuły model jest pytany osobno, już tylko na podstawie opisu. Nowy tag nie wymaga więc czytania od nowa. Przy okazji zwykła AI dodaje postacie i inne Twoje tagi, które widać na stronach.

Wyniki są w grupie **Komiks** w akceptacji, propozycjach i Twoich tagach. Gotowe tagi fabuły (`betrayal`, `revenge`...) są w Bibliotece w grupie **Komiks**, tam możesz je zbanować. Własny dodasz przyciskiem **+** w tej grupie albo przez **⋮ → Szukaj też w komiksach** przy tagu. Po kilku decyzjach AI podnosi lub obniża próg dla danego tagu.

Model często myli, kto jest kim, więc traktuj jego tagi jako propozycje.

## Duplikaty

- **Usuń duplikaty** pokazuje tylko pliki identyczne co do bajtu.
- **Wyglądają tak samo** pokazuje ten sam obraz w innym rozmiarze lub jakości. Pojawia się przy tworzeniu historii. Najlepsza kopia zostaje i dostaje tagi oraz serduszko pozostałych.

Zawsze zostaje co najmniej jedna sztuka, a przed usunięciem jest pytanie o potwierdzenie.

## Kopia danych

**Kopia danych** (menu ⋮ w galerii) zapisuje tagi, historie i serduszka do pliku, który można wczytać na drugim telefonie. Są w niej też składniki tagów, bany, typy folderów i kolejność stron.

**Automatyczna kopia.** Raz w tygodniu, przy otwarciu galerii, taki sam plik zapisuje się w `Documents/Galeryon`. Zostaje najwyżej 5 ostatnich, a starsze niż miesiąc usuwają się same (najnowsza zostaje zawsze). Na tym samym ekranie wczytasz każdą z nich i zmienisz folder. Wczytanie dodaje dane do obecnych, niczego nie usuwa.

Nie ma w niej zdjęć, trzeba je skopiować osobno. Na drugim telefonie uruchom potem **Analizuj**, żeby AI obejrzało je od nowa.

## Dla programistów

Nowy kod jest w `app/src/main/kotlin/org/fossify/gallery/extras`, a testy w `app/src/test`.

```
./gradlew testFossDebugUnitTest assembleFossDebug
```

Każda zmiana w gałęzi `main` uruchamia testy i buduje nowe wydanie, chyba że opis commita zawiera `[skip ci]`.
Potrzebne są dwa sekrety repozytorium (Settings → Secrets and variables → Actions): `KEYSTORE_BASE64` i `KEYSTORE_PASSWORD`.
Klucza nie wolno zgubić ani zmienić, bo Android nie zainstaluje nowej wersji na starą.

## Licencja i autorzy

GPL-3.0, tak jak oryginał. Autorami oryginalnej aplikacji są twórcy [Fossify](https://github.com/FossifyOrg) i Simple Mobile Tools.

Model to [WD ViT Tagger v3](https://huggingface.co/SmilingWolf/wd-vit-tagger-v3) autorstwa SmilingWolf, na licencji Apache 2.0.
Zmiany: wagi zaokrąglone do 8 bitów i drugie wyjście z cechami obrazu. Działa na ONNX Runtime (MIT).

Tag `ai generated` rozpoznaje [anime_ai_check](https://huggingface.co/deepghs/anime_ai_check) (wersja `mobilenetv3_sce_dist`) autorstwa deepghs, na licencji MIT.

Komiksy czyta [Qwen3.5-4B](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF) na licencji Apache 2.0, uruchamiany przez [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT).
