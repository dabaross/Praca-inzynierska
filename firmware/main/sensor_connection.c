#include <assert.h>
#include <inttypes.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>

#include "cJSON.h"
#include "esp_event.h"
#include "esp_log.h"
#include "esp_mac.h"
#include "esp_netif.h"
#include "esp_random.h"
#include "esp_wifi.h"
#include "mqtt_client.h"
#include "nvs_flash.h"
#include "frame_monitor.h"

#include "legacy_scan.h"
#include "sensor_connection.h"
#define WIFI_MAX_RETRIES 5

static const char *TAG = "wifi_scan";

static esp_mqtt_client_handle_t mqtt_client = NULL;
static bool mqtt_started = false;
#ifndef CONFIG_FRAME_MONITOR
static unsigned int wifi_retry_count = 0;


#endif

static void mqtt_event_handler(void *arg,
                               esp_event_base_t event_base,
                               int32_t event_id,
                               void *event_data)
{
    (void)arg;
    (void)event_base;

    esp_mqtt_event_handle_t event = event_data;

    switch ((esp_mqtt_event_id_t)event_id) {
    case MQTT_EVENT_CONNECTED:
        ESP_LOGI(TAG, "Połączono z brokerem MQTT");
#ifdef CONFIG_FRAME_MONITOR
        frame_monitor_set_mqtt_client(event->client);
#else
        publish_pending_scan(event->client);
#endif
        break;

    case MQTT_EVENT_PUBLISHED:
#ifndef CONFIG_FRAME_MONITOR
        acknowledge_scan(event->msg_id);
#endif
        break;

    case MQTT_EVENT_DISCONNECTED:
#ifdef CONFIG_FRAME_MONITOR
        frame_monitor_set_mqtt_client(NULL);
#endif
        ESP_LOGW(TAG, "Rozłączono z brokerem MQTT");
        break;

    case MQTT_EVENT_ERROR:
        ESP_LOGE(TAG, "Błąd klienta MQTT");
        break;

    default:
        break;
    }
}

static void mqtt_start(void)
{
    if (mqtt_started) {
        return;
    }

    const esp_mqtt_client_config_t mqtt_config = {
        .broker.address.uri = CONFIG_MQTT_BROKER_URI,
#ifdef CONFIG_FRAME_MONITOR
        .outbox.limit = 8192,
#endif
    };

    mqtt_client = esp_mqtt_client_init(&mqtt_config);
    if (mqtt_client == NULL) {
        ESP_LOGE(TAG, "Nie udało się utworzyć klienta MQTT");
        return;
    }

    ESP_ERROR_CHECK(esp_mqtt_client_register_event(
        mqtt_client, ESP_EVENT_ANY_ID, mqtt_event_handler, NULL));
    ESP_ERROR_CHECK(esp_mqtt_client_start(mqtt_client));
    mqtt_started = true;
}

static void wifi_event_handler(void *arg,
                               esp_event_base_t event_base,
                               int32_t event_id,
                               void *event_data)
{
    (void)arg;

#ifdef CONFIG_FRAME_MONITOR
    if (event_base == WIFI_EVENT && event_id == WIFI_EVENT_STA_CONNECTED) {
        const wifi_event_sta_connected_t *event = event_data;
        frame_monitor_set_channel(event->channel);
    }
#endif
    if (event_base == WIFI_EVENT && event_id == WIFI_EVENT_STA_DISCONNECTED) {
        const wifi_event_sta_disconnected_t *event = event_data;
        ESP_LOGW(TAG, "Rozłączono z Wi-Fi, kod przyczyny: %u", event->reason);

#ifdef CONFIG_FRAME_MONITOR
        frame_monitor_set_channel(0);
        ESP_ERROR_CHECK_WITHOUT_ABORT(esp_wifi_connect());
#else
        if (wifi_retry_count < WIFI_MAX_RETRIES) {
            ++wifi_retry_count;
            ESP_LOGI(TAG, "Ponowna próba połączenia: %u/%u",
                     wifi_retry_count, (unsigned int)WIFI_MAX_RETRIES);
            ESP_ERROR_CHECK(esp_wifi_connect());
        } else {
            ESP_LOGE(TAG, "Przekroczono limit prób połączenia z Wi-Fi");
        }
#endif
    } else if (event_base == IP_EVENT && event_id == IP_EVENT_STA_GOT_IP) {
        const ip_event_got_ip_t *event = event_data;
#ifndef CONFIG_FRAME_MONITOR
        wifi_retry_count = 0;
#endif

        ESP_LOGI(TAG, "Połączono z Wi-Fi. Adres IP: " IPSTR,
                 IP2STR(&event->ip_info.ip));
        mqtt_start();
    }
}

void start_sensor_connection(void)
{
    ESP_ERROR_CHECK(esp_netif_init());
    ESP_ERROR_CHECK(esp_event_loop_create_default());

    esp_netif_t *sta_netif = esp_netif_create_default_wifi_sta();
    assert(sta_netif != NULL);

    wifi_init_config_t wifi_init_config = WIFI_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_wifi_init(&wifi_init_config));

    ESP_ERROR_CHECK(esp_event_handler_register(
        WIFI_EVENT, WIFI_EVENT_STA_DISCONNECTED, wifi_event_handler, NULL));
#ifdef CONFIG_FRAME_MONITOR
    ESP_ERROR_CHECK(esp_event_handler_register(
        WIFI_EVENT, WIFI_EVENT_STA_CONNECTED, wifi_event_handler, NULL));
#endif
    ESP_ERROR_CHECK(esp_event_handler_register(
        IP_EVENT, IP_EVENT_STA_GOT_IP, wifi_event_handler, NULL));

    ESP_ERROR_CHECK(esp_wifi_set_mode(WIFI_MODE_STA));
    ESP_ERROR_CHECK(esp_wifi_start());

#ifndef CONFIG_FRAME_MONITOR
    prepare_scan();

#endif

    wifi_config_t wifi_config = {
        .sta = {
            .ssid = CONFIG_WIFI_SSID,
            .password = CONFIG_WIFI_PASSWORD,
        },
    };

    ESP_ERROR_CHECK(esp_wifi_set_config(WIFI_IF_STA, &wifi_config));
#ifdef CONFIG_FRAME_MONITOR
    frame_monitor_start();
#endif
    ESP_LOGI(TAG, "Łączenie z siecią: %s", CONFIG_WIFI_SSID);
    ESP_ERROR_CHECK(esp_wifi_connect());
}
