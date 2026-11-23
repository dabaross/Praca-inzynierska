# Struktura projektu

| Dotychczas w wifi-anomaly-poc/ | Obecnie od katalogu głównego | Odpowiedzialność |
| --- | --- | --- |
| scan/ | firmware/ | ESP-IDF, połączenie i odbiór ramek |
| wifi-ai-analyzer/ | backend/ | Spring Boot, zapis pomiarów, detekcja i panel |
| docker-compose.yml i mosquitto/ | infra/ | PostgreSQL i broker; nazwa projektu Compose zachowuje dotychczasowy wolumen |
| demo.py | scripts/demo.py | Syntetyczna próba integracji |
| WINDOW_PROTOCOL.md | docs/WINDOW_PROTOCOL.md | Format wiadomości MQTT |
