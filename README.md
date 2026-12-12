# Antykostka (Fabric, Minecraft 1.21.4)

Mod kliencki: gdy ktos da Ci eventowke, ktora miesza pasek (hotbar),
jeden klawisz (domyslnie **K**) przywraca poprzedni uklad.

- **K** - przywroc pasek
- **J** - recznie zapisz aktualny uklad paska
- Uklad zapisuje sie tez sam: po wejsciu do swiata i po zamknieciu ekwipunku (E).
- Klawisze zmienisz w Opcje -> Sterowanie -> Antykostka.

## Budowanie .jar
Wymagania: Java 21 + Gradle 8.12+ (albo wygeneruj wrapper: `gradle wrapper --gradle-version 8.12`).

    cd antykostka
    gradle build          (Windows i z wrapperem: gradlew.bat build / ./gradlew build)

Gotowy plik: `build/libs/antykostka-1.0.0.jar` (NIE bierz `-sources.jar`).
Wrzuc go do folderu `mods` razem z Fabric Loader i Fabric API (1.21.4).

## Uwagi
- Pasuje elementy po typie przedmiotu i nazwie. Nowo podniesione przedmioty po zapisie
  zostana tam, gdzie leza.
- Mod dziala tylko po stronie klienta, na serwerze nie trzeba nic instalowac.
  Zamiana slotow to zwykle klikniecia, ale serwery z regulaminem anty-modowym
  moga takie mody zabraniac - sprawdz zasady serwera.
