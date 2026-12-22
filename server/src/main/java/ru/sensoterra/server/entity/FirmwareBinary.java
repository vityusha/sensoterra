package ru.sensoterra.server.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "firmware_binary")
@Getter
@Setter
public class FirmwareBinary {
    @Id
    @Column(name = "release_id")
    private Long releaseId;

    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] content;
}
