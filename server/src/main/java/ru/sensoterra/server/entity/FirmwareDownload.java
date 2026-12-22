package ru.sensoterra.server.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Entity
@Table(name = "firmware_download")
@Getter
@Setter
public class FirmwareDownload {
    @Id
    private UUID token;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "device_id", nullable = false)
    private FirmwareDispatch dispatch;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "release_id", nullable = false)
    private FirmwareRelease release;
}
