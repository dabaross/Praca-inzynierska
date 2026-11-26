# Wi-Fi anomaly PoC

ESP32 liczy ramki zarządzające wybranej sieci Wi-Fi 2,4 GHz w oknach po 5 sekund.
Mosquitto przekazuje okna do Spring Boot, a backend zapisuje je w PostgreSQL.
Panel pokazuje wynik detektora kNN.
Firmware może też wykonać dotychczasowy skan sieci.

- `firmware/` — aktywny firmware ESP-IDF; konfiguracja i format wiadomości w [instrukcji firmware](firmware/README.md).
- `backend/` — backend Spring Boot, Java 21 i Maven Wrapper.
- `infra/mosquitto/config/` — konfiguracja brokera MQTT.
- `infra/docker-compose.yml` — lokalny broker Mosquitto i PostgreSQL.
- `docs/WINDOW_PROTOCOL.md` — wspólny format okna dla ESP32, backendu i próby syntetycznej.

## Uruchomienie lokalne na Ubuntu

Z katalogu głównego repozytorium uruchom usługi:

```bash
docker compose -f infra/docker-compose.yml up -d
```

Następnie uruchom backend:

```bash
cd backend
./mvnw spring-boot:run
```

W drugim terminalu, także w katalogu głównego repozytorium, wykonaj
`python3 scripts/demo.py`. Skrypt wymaga działających usług Docker Compose i backendu.
Testy Javy uruchom poleceniem `cd backend && ./mvnw test`.

Konfiguracja backendu znajduje się w `backend/src/main/resources/application.properties`.
Firmware skonfiguruj i wgraj zgodnie z instrukcją w `firmware/README.md`.

## Próba bez ESP32

Po uruchomieniu usług i backendu otwórz [panel](http://localhost:8080).
Z katalogu głównego repozytorium uruchom:

```bash
python3 scripts/demo.py
```

Skrypt publikuje syntetyczny strumień `demo-...`, sprawdza sesję uczącą, kalibrację progu i ocenę. Wybierz ten strumień w panelu, aby obejrzeć zapisane wyniki.

## Pomiar własnej sieci

1. Skonfiguruj punkt dostępowy 2,4 GHz na stałym kanale i szerokości 20 MHz. Podłącz komputer do sieci i wpisz w konfiguracji sensora BSSID, SSID, hasło oraz adres brokera.
2. Wybierz strumień w panelu i rozpocznij sesję uczącą podczas zwykłego ruchu. Zakończ ją po zebraniu co najmniej 30 okien z Beacon. Kliknij **Utwórz model**.
3. W osobnych sesjach kalibracji dobierz próg wyniku. Zapisanie progu tworzy kolejny model. Wybierz jego numer przed rozpoczęciem końcowej oceny.
4. Po zakończeniu sesji wybierz ją z listy historii. Pobierz CSV całej sesji, również uczącej. Każda ocena zachowuje model użyty podczas odbioru.

Na Ubuntu z zainstalowanym ESP-IDF i podłączonym ESP32 użyj osobnego terminala:

```bash
source ~/esp/esp-idf/export.sh
cd firmware
idf.py menuconfig
idf.py build
idf.py -p /dev/ttyUSB0 flash monitor
```

W `menuconfig` wpisz BSSID TP-Linka, włącz monitor oraz ustaw URI brokera na
`mqtt://ADRES_IP_UBUNTU:1883`. W razie innego portu szeregowego podstaw jego
ścieżkę zamiast `/dev/ttyUSB0`. Dane urządzenia są w lokalnym `firmware/sdkconfig`
poza Gitem. Wyniki można też obserwować poleceniem
`docker compose -f infra/docker-compose.yml exec mosquitto mosquitto_sub -t wifi/window -v` z katalogu PoC.

## Jak działa wykrywanie

kNN porównuje wartości Deauthentication i Disassociation przeliczone na 5 s ze wszystkimi poprawnymi oknami zakończonej sesji uczącej. Skala każdej cechy to jej odchylenie standardowe w zbiorze uczącym (minimum 1). Wynik jest średnią odległości do trzech najbliższych okien. Początkowy próg wynosi 5 (`DETECTOR_SCORE_THRESHOLD`). Okna bez Beacon pozostają bez oceny. Backend zapisuje model, wynik i decyzję podczas odbioru.

## Zasady wersjonowania

Repozytorium przechowuje źródła, manifesty zależności, `firmware/dependencies.lock`
i współdzielone ustawienia `firmware/sdkconfig.defaults`.
Wyniki kompilacji (`build/`, `target/`), pobrane komponenty (`managed_components/`),
lokalny `sdkconfig`, ustawienia IDE, kopie zapasowe i pliki robocze MQTT
pozostają poza Git. Archiwów eksportowanych z projektu nie dodawaj do repozytorium.
Jedyną utrzymywaną wersją firmware jest `firmware/main/`.
