idf_component_register(SRCS "main.c" "central.c" "base.c" "wifi_rollback.c" INCLUDE_DIRS "." PRIV_REQUIRES esp_event esp_netif nvs_flash esp_wifi mbedtls esp_driver_gpio esp_timer bt esp_system)
