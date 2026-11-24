#pragma once
#include "mqtt_client.h"

void prepare_scan(void);
void publish_pending_scan(esp_mqtt_client_handle_t client);
void acknowledge_scan(int message_id);
