package ru.sensoterra.server.repository;

import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import ru.sensoterra.server.entity.FirmwareRelease;
import ru.sensoterra.server.entity.FirmwareTarget;

import java.util.List;

@Repository
public interface FirmwareReleaseRepository extends JpaRepository<FirmwareRelease, Long> {
    boolean existsByTargetAndSensorTypeAndVersion(FirmwareTarget target, Short sensorType, long version);

    boolean existsByTargetAndSensorTypeIsNullAndVersion(FirmwareTarget target, long version);

    List<FirmwareRelease> findAllOrderByIdDesc();
}
