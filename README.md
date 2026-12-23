# Galeryon

Prywatna galeria na Androida, oparta na [Fossify Gallery](https://github.com/FossifyOrg/Gallery) 1.14.3.

## Co jest dodane

- **Prawdziwe drzewo folderów**: podfoldery są w swoim folderze, a jedyny folder otwiera się sam.
- **Trwała kolejność folderów**, osobna dla każdego poziomu.
- **Historie**: kilka zdjęć pokazywanych zawsze po kolei.
- **Losuj zdjęcia** w folderze, bez powtórek i razem z historiami.
- **Tagi** i filtrowanie po nich we wszystkich folderach.
- **Dla Ciebie**: przewijany zestaw zdjęć, który uczy się z serduszek.
- **Usuwanie duplikatów**: tylko pliki identyczne co do bajtu, zawsze zostaje jedna sztuka.
- **Kopia historii, tagów i serduszek** do pliku, na drugi telefon.

Nowy kod jest w `app/src/main/kotlin/org/fossify/gallery/extras`, a testy w `app/src/test`.

## Instalacja

Pobierz plik `.apk` z zakładki [Releases](../../releases/latest).

## Budowanie

Każda zmiana w gałęzi `main` buduje nowe wydanie. Potrzebne są dwa sekrety repozytorium
(Settings > Secrets and variables > Actions): `KEYSTORE_BASE64` i `KEYSTORE_PASSWORD`.
Klucza nie wolno zgubić ani zmienić, bo Android nie zainstaluje nowej wersji na starą.

## Licencja

GPL-3.0, tak jak oryginał. Autorami oryginalnej aplikacji są twórcy Fossify i Simple Mobile Tools.

## AI agent

Tags photos on the phone, only when started by hand. The app has no internet permission.
The model is [WD ViT Tagger v3](https://huggingface.co/SmilingWolf/wd-vit-tagger-v3) by SmilingWolf, Apache License 2.0,
changed here: weights rounded to 8 bits and a second output with the image features. It runs on ONNX Runtime (MIT).
