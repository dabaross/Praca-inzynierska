# Odbiornik ESP32

Domyślny tryb monitoruje ramki zarządzające wybranego BSSID w paśmie 2,4 GHz. ESP32 jako klient tego punktu odbiera ramki na kanale połączenia i wysyła pięciosekundowe okna przez MQTT z QoS 1 na temat `wifi/window`. Zmiana kanału lub utrata połączenia przerywa pomiar okna. [Format wiadomości](../docs/WINDOW_PROTOCOL.md).

Z katalogu głównego repozytorium z aktywnym ESP-IDF 6.2 wykonaj:

```bash
cd firmware
idf.py menuconfig
```

W menu **Konfiguracja sensora Wi-Fi** pozostaw włączony monitor ramek. Wprowadź SSID, hasło, BSSID, identyfikator sensora i URI brokera na komputerze pomiarowym. BSSID ma postać sześciu oktetów szesnastkowych rozdzielonych dwukropkami. Przy wcześniejszym lokalnym sdkconfig sprawdź wybrany tryb w menuconfig.

```bash
idf.py build
idf.py -p /dev/ttyUSB0 flash monitor
```

Dobierz port podłączonego urządzenia. Po połączeniu sprawdź w panelu strumień i czas odbioru kolejnych okien z Beacon. Konfiguracja urządzenia i dane Wi-Fi pozostają lokalne w sdkconfig. Zależności projektu opisuje dependencies.lock.

Wyłączenie monitora przywraca pomocniczy jednorazowy skan na `wifi/scan`. Backend zapisuje go w dotychczasowych tabelach z unikalnym scanId. Skan nie uczestniczy w detekcji kNN.
