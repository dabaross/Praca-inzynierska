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

#ifndef CONFIG_FRAME_MONITOR
#define DEFAULT_SCAN_LIST_SIZE CONFIG_EXAMPLE_SCAN_LIST_SIZE
static const char *TAG = "wifi_scan";
/*
 * JSON jest tworzony zaraz po skanie, ale wysyłany dopiero po połączeniu MQTT.
 * Pozostaje w pamięci aż broker potwierdzi publikację QoS 1.
 */
static char *pending_scan_json = NULL;
static int pending_publish_id = -1;

static void create_scan_id(char output[33])
{
    const uint32_t part_1 = esp_random();
    const uint32_t part_2 = esp_random();
    const uint32_t part_3 = esp_random();
    const uint32_t part_4 = esp_random();

    snprintf(output, 33, "%08" PRIx32 "%08" PRIx32 "%08" PRIx32 "%08" PRIx32,
             part_1, part_2, part_3, part_4);
}

static char *build_scan_json(const wifi_ap_record_t *ap_info,
                             uint16_t records_stored,
                             uint16_t total_detected)
{
    char scan_id[33];
    create_scan_id(scan_id);

    cJSON *root = cJSON_CreateObject();
    cJSON *access_points = cJSON_CreateArray();

    if (root == NULL || access_points == NULL) {
        cJSON_Delete(root);
        cJSON_Delete(access_points);
        return NULL;
    }

    /* Najpierw przekazujemy własność tablicy do root. Od tego miejsca
     * pojedyncze cJSON_Delete(root) zwalnia całe budowane drzewo. */
    if (!cJSON_AddItemToObject(root, "accessPoints", access_points)) {
        cJSON_Delete(access_points);
        cJSON_Delete(root);
        return NULL;
    }

    if (cJSON_AddNumberToObject(root, "schemaVersion", 1) == NULL ||
        cJSON_AddStringToObject(root, "scanId", scan_id) == NULL ||
        cJSON_AddStringToObject(root, "sensorId", CONFIG_SENSOR_ID) == NULL ||
        cJSON_AddNumberToObject(root, "totalDetected", total_detected) == NULL ||
        cJSON_AddNumberToObject(root, "resultsStored", records_stored) == NULL) {
        cJSON_Delete(root);
        return NULL;
    }

    for (uint16_t i = 0; i < records_stored; ++i) {
        char bssid[18];
        snprintf(bssid, sizeof(bssid), MACSTR, MAC2STR(ap_info[i].bssid));

        cJSON *access_point = cJSON_CreateObject();
        if (access_point == NULL ||
            cJSON_AddStringToObject(access_point, "ssid",
                                    (const char *)ap_info[i].ssid) == NULL ||
            cJSON_AddStringToObject(access_point, "bssid", bssid) == NULL ||
            cJSON_AddNumberToObject(access_point, "rssi", ap_info[i].rssi) == NULL ||
            cJSON_AddNumberToObject(access_point, "channel", ap_info[i].primary) == NULL ||
            cJSON_AddNumberToObject(access_point, "authMode",
                                    (int)ap_info[i].authmode) == NULL ||
            !cJSON_AddItemToArray(access_points, access_point)) {
            cJSON_Delete(access_point);
            cJSON_Delete(root);
            return NULL;
        }
    }

    char *json = cJSON_PrintUnformatted(root);
    cJSON_Delete(root);
    return json;
}

void publish_pending_scan(esp_mqtt_client_handle_t client)
{
    if (pending_scan_json == NULL) {
        ESP_LOGW(TAG, "Brak przygotowanego skanu do wysłania");
        return;
    }

    if (pending_publish_id >= 0) {
        ESP_LOGI(TAG, "Skan oczekuje już na potwierdzenie, id: %d",
                 pending_publish_id);
        return;
    }

    const int message_id = esp_mqtt_client_publish(
        client,
        CONFIG_MQTT_SCAN_TOPIC,
        pending_scan_json,
        0,
        1,
        0);

    if (message_id < 0) {
        ESP_LOGE(TAG, "Nie udało się zlecić publikacji skanu");
        return;
    }

    pending_publish_id = message_id;
    ESP_LOGI(TAG, "Zlecono publikację skanu na %s, id: %d",
             CONFIG_MQTT_SCAN_TOPIC, message_id);
}

void prepare_scan(void)
{
    wifi_scan_config_t scan_config = {
        .show_hidden = true,
    };
    ESP_ERROR_CHECK(esp_wifi_scan_start(&scan_config, true));

    uint16_t total_detected = 0;
    uint16_t records_stored = DEFAULT_SCAN_LIST_SIZE;
    wifi_ap_record_t ap_info[DEFAULT_SCAN_LIST_SIZE];
    memset(ap_info, 0, sizeof(ap_info));

    ESP_ERROR_CHECK(esp_wifi_scan_get_ap_num(&total_detected));
    ESP_ERROR_CHECK(esp_wifi_scan_get_ap_records(&records_stored, ap_info));

    ESP_LOGI(TAG, "Wykryto BSS: %u, zapisano w wiadomości: %u",
             total_detected, records_stored);

    for (uint16_t i = 0; i < records_stored; ++i) {
        ESP_LOGI(TAG,
                 "SSID=%s BSSID=" MACSTR " RSSI=%d auth=%d channel=%u",
                 (const char *)ap_info[i].ssid,
                 MAC2STR(ap_info[i].bssid),
                 ap_info[i].rssi,
                 (int)ap_info[i].authmode,
                 ap_info[i].primary);
    }

    pending_scan_json = build_scan_json(ap_info, records_stored, total_detected);
    if (pending_scan_json == NULL) {
        ESP_LOGE(TAG, "Nie udało się zbudować JSON-a skanu");
        ESP_ERROR_CHECK(ESP_ERR_NO_MEM);
    }

    ESP_LOGI(TAG, "Przygotowany JSON: %s", pending_scan_json);
}

void acknowledge_scan(int message_id)
{
    ESP_LOGI(TAG, "Broker potwierdził publikację, id: %d", message_id);

    if (message_id == pending_publish_id) {
        cJSON_free(pending_scan_json);
        pending_scan_json = NULL;
        pending_publish_id = -1;
        ESP_LOGI(TAG, "Skan dostarczony do brokera i usunięty z RAM");
    }
}
#endif
