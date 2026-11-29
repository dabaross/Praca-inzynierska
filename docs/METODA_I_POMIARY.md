# Metoda i zapis pomiarów

ESP32 obserwuje ramki zarządzające jednego BSSID na kanale swojego połączenia 2,4 GHz. Co około 5 sekund publikuje liczniki przez MQTT. Spring Boot waliduje wiadomość i zapisuje okno, przypisanie do aktywnej sesji danego strumienia oraz ocenę w jednej transakcji PostgreSQL. Ponowna dostawa tego samego identyfikatora pozostawia pierwszy zapis. Panel odpytuje backend co 5 sekund. [Pola i ograniczenia protokołu](WINDOW_PROTOCOL.md).

## Obliczenie

Wektor okna to (Deauthentication, Disassociation), każda współrzędna równa się surowemu licznikowi pomnożonemu przez 5000 / durationMs. Dla każdej współrzędnej j zbioru uczącego liczymy średnią μj i skalę sj = max(1, √(Σ(xij − μj)² / N)). Odległość od okna uczącego y wynosi √(Σj ((xj − yj) / sj)²). Wariant prototypu knn-mean3-v1 przyjmuje średnią trzech najmniejszych odległości jako score. Alarm zachodzi dla score ≥ próg. Wersja modelu przechowuje próg, skale, k, sesję i identyfikatory obserwacji odniesienia.

Opis pracy powinien rozróżniać tę średnią od omawianej w rozdziale 1 odległości do k-tego sąsiada. Do modelu wchodzą dokładnie dwie cechy. Beacon służy do oceny jakości obserwacji. Retry opisuje retransmisje już wliczone do liczników podtypów. Jeżeli wszystkie poprawne przykłady uczące mają oba liczniki zerowe, skale wynoszą 1 i wynik odpowiada odległości od (0,0).

## Sesje na stanowisku

1. Wybierz sensor, BSSID i kanał. Sprawdź bieżący odbiór i obecność Beacon. Rozpocznij nazwaną sesję uczącą w zwykłym ruchu lub podczas naturalnego rozłączenia własnego klienta. Zadbaj o brak kontrolowanej emisji. Zakończ sesję i utwórz model. Minimum techniczne to 30 poprawnych okien. O reprezentatywności decydują warunki i długość obserwacji.
2. Z wybranym modelem nagraj oddzielne sesje kalibracji progu. Początkowa wartość wynosi 5. Niższy próg zwiększa liczbę okien kwalifikujących się do alarmu. Każdy zapis nowego progu tworzy osobny model. Zapisz wybrany model przed oceną końcową.
3. Dla oceny nagraj osobne sesje zwykłego ruchu, naturalnego rozłączenia klienta oraz przewidzianych scenariuszy laboratoryjnych Deauthentication i Disassociation. Etykietę i notatkę nadaje operator. Zostaw kilka spokojnych okien przed zdarzeniem i po nim. Rzeczywiste rozłączenie telefonu odnotuj osobno. Potwierdzenie scenariusza Disassociation pozostaje zadaniem stanowiskowym.
4. W historii wybierz zakończoną sesję, sprawdź liczbę okien ocenionych i nieocenionych, pobierz pełny CSV. Zachowaj też CSV sesji uczącej, numer modelu, identyfikator wersji kodu i warunki doświadczenia. Wiersze uczące z Beacon > 0 są zbiorem odniesienia. Pole modelId okna uczącego jest puste, bo w chwili jego odbioru przyszły model jeszcze nie istniał. W CSV ocenianej sesji trainingSession wskazuje sesję odniesienia.

## Interpretacja

Brak Beacon, brak modelu, dane uczące i pomiary sprzed zapisu ocen mają jawny stan i puste pola oceny. Wynik dodatni oznacza nietypowe nasilenie obserwowanych ramek; do potwierdzenia rozłączenia lub przyczyny potrzebna jest osobna obserwacja. W scenariuszu normalnym częstość fałszywych alarmów na poziomie okien to liczba alarmów podzielona przez liczbę **ocenionych** okien, o ile mianownik jest dodatni.

receivedAt i granice sesji dotyczą odbioru w backendzie. Opóźnienia transmisji wpływają na te czasy. ESP32 jako klient obserwowanej sieci pomija niepełne okna przy zmianie połączenia. Przerwa w odbiorze nie wyznacza liczby utraconych ramek ani dokładnego opóźnienia detekcji. Strumienie demo- zawierają wyłącznie dane syntetyczne. Wyniki badań wymagają osobnych pomiarów fizycznych.
