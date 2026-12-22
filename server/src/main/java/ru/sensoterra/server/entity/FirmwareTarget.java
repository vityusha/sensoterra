package ru.sensoterra.server.entity;

public enum FirmwareTarget {
    ESP_MAIN, ESP_SUB, ESP_SENSORB, STM_SENSORB, ESP_SENSORA, STM_SENSORA;

    public boolean isSensor() {
        return this != ESP_MAIN && this != ESP_SUB;
    }
}
