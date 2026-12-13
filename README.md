# Turbo Triki – Android

Wyścigówka z widokiem z góry na Androida, sterowana **przechyłem telefonu**.

## Pobierz

**[⬇ Pobierz turbo-triki.apk](https://github.com/kubasco/turbo-triki-android/releases/latest/download/turbo-triki.apk)**
(Android 8.0 lub nowszy, [wszystkie wersje](https://github.com/kubasco/turbo-triki-android/releases))

Otwórz pobrany plik na telefonie. Android poprosi o zgodę na instalację z tego źródła
(przeglądarki lub menedżera plików) – to normalne dla aplikacji spoza Sklepu Play.

## Sterowanie

- **przechył telefonu w lewo/prawo** – skręt (czujnik grawitacji, a gdy go brak – akcelerometr),
- **przytrzymanie palca na ekranie** – turbo,
- **dotknięcie** – start / jeszcze raz.

## Gra

- Intro: czerwony sportowy sedan obracający się w 3D na platformie.
- 4 pasy, zawsze min. 2 wolne. Uderzenie bokiem spycha auto (poślizg, ogień, wybuch przy krawężniku),
  zepchnięte auto wbite w inne wysadza oba, nabija COMBO i oddaje życie. Uderzenie od tyłu = minus życie.
- Co 3–6 rzędów para aut obok siebie – idealna do zepchnięcia jednego na drugie.
- Prezenty: niebieski – mega auto na 2 pasy (3 s), żółty – nowy kolor, czerwony – 100 km/h (5 s).
- Poziomy co 100 000 pkt (więcej aut). Poziom 1 – 3 życia, od poziomu 2 limit 5.
- Pasek postępu po prawej; 1 000 000 pkt (10 poziomów) = ekran wygranej z tańczącym ludzikiem.
- Rekord zapisany w pamięci telefonu, wibracje przy zderzeniach.

## Budowanie

Wymaga JDK 17 i Android SDK (platforma 35, build-tools 35.0.0). Ścieżka do SDK w `local.properties`
(`sdk.dir=...`, plik nie jest w repo).

```bash
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Instalacja na telefonie z włączonym debugowaniem USB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Bez dodatkowych bibliotek: Kotlin + `SurfaceView`/`Canvas`, minSdk 26 (Android 8.0).
