# Konfiguracja i uruchomienie demonstratora

## 1. Otwórz katalog główny

W terminalu przejdź do katalogu repozytorium i sprawdź wersję:

```bash
cd "$(git rev-parse --show-toplevel)"
git status -sb
git log -1 --oneline
```

Otwórz ten sam katalog w IDE. Rozpoznasz go po folderach `backend/`, `firmware/`, `infra/` i `scripts/`. W IntelliJ możesz wczytać `backend/pom.xml` jako projekt Maven.

## 2. Sprawdź narzędzia

Do demonstracji na Ubuntu potrzebujesz JDK 21, Pythona 3 oraz uruchomionego Dockera z Compose. Backend korzysta z dołączonego Maven Wrappera. Pierwsze uruchomienie może pobrać obrazy i zależności.

```bash
java -version
python3 --version
docker compose version
docker info
```

## 3. Uruchom PostgreSQL i Mosquitto

Z katalogu głównego repozytorium:

```bash
docker compose -f infra/docker-compose.yml up -d
docker compose -f infra/docker-compose.yml ps
```

Mosquitto używa portu 1883, a PostgreSQL portu 5432. Jeśli któryś port jest zajęty, sprawdź, czy nadal działa stara instancja. Łączenie z bazą konfiguruje `backend/src/main/resources/application.properties`.

## 4. Uruchom backend i otwórz panel

W pierwszym terminalu:

```bash
cd backend
./mvnw spring-boot:run
```

Otwórz [panel](http://localhost:8080). Przed uruchomieniem demonstracji poczekaj, aż panel potwierdzi dostępność aplikacji i połączenie z brokerem MQTT.

## 5. Sprawdź działanie bez ESP32

W drugim terminalu, z katalogu głównego:

```bash
python3 scripts/demo.py
```

Wybierz w panelu strumień `demo-…` wypisany przez skrypt. W historii wybierz zakończoną sesję i pobierz CSV. Skrypt tworzy sesję uczącą, model i sesje pomiarowe na danych syntetycznych. Dłuższy test eksportu uruchomisz przez `DEMO_LONG=1 python3 scripts/demo.py`.

## 6. Skonfiguruj fizyczny ESP32

Przygotuj ESP-IDF 6.2 na komputerze. Poniższe polecenia zakładają instalację w `~/esp/esp-idf`. W razie innej lokalizacji dostosuj ścieżkę.

```bash
source ~/esp/esp-idf/export.sh
cd firmware
idf.py --version
idf.py menuconfig
```

W menu **Konfiguracja sensora Wi-Fi** ustaw SSID i hasło sieci 2,4 GHz, BSSID punktu dostępowego, identyfikator sensora i URI brokera w postaci `mqtt://ADRES_IP_KOMPUTERA:1883`. Pozostaw monitor ramek włączony i temat `wifi/window`. Komputer z brokerem musi być osiągalny z sieci ESP32.

```bash
idf.py build
idf.py -p /dev/ttyUSB0 flash monitor
```

Zastąp `/dev/ttyUSB0` faktycznym portem urządzenia. Po połączeniu wybierz w panelu fizyczny sensor i sprawdź, czy pojawiają się kolejne okna z Beacon. Szczegóły konfiguracji znajdziesz w [instrukcji odbiornika](../firmware/README.md).

## 7. Zapisz pomiar i zakończ pracę

W panelu rozpocznij sesję uczącą. Po zebraniu co najmniej 30 okien z Beacon zakończ ją i utwórz model. Dobierz próg w osobnej sesji kalibracji, następnie zapisz sesję oceny i pobierz CSV. [Metoda i procedura pomiarowa](METODA_I_POMIARY.md).

Zatrzymaj backend przez Ctrl+C. Z katalogu głównego zatrzymaj usługi infrastruktury poleceniem `docker compose -f infra/docker-compose.yml stop`. Zapisane dane pozostaną w wolumenie PostgreSQL.
