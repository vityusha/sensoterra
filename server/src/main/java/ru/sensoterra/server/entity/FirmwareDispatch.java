package ru.sensoterra.server.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "firmware_dispatch")
@Getter
@Setter
public class FirmwareDispatch {
    @Id
    @Column(name = "device_id")
    private Long deviceId;
}
