package ru.sensoterra.server.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "firmware_release",
        uniqueConstraints = @UniqueConstraint(columnNames = {"target", "sensor_type", "version"}))
@Getter
@Setter
public class FirmwareRelease {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private FirmwareTarget target;

    @Column(name = "sensor_type")
    private Short sensorType;

    @Column(nullable = false)
    private long version;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(name = "change_notes", nullable = false, length = 4000)
    private String changeNotes;

    @Column(name = "public_available", nullable = false)
    private boolean publicAvailable;

    @Column(nullable = false)
    private boolean withdrawn;

    @Column(name = "dispatch_prepared", nullable = false)
    private boolean dispatchPrepared;
}
