package ru.sensoterra.server.service;

import io.micronaut.http.HttpStatus;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import ru.sensoterra.server.entity.FirmwareBinary;
import ru.sensoterra.server.entity.FirmwareRelease;
import ru.sensoterra.server.entity.FirmwareTarget;
import ru.sensoterra.server.repository.FirmwareReleaseRepository;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

@Singleton
public class FirmwareReleaseService {
    public static final int MAX_FILE_BYTES = 1024 * 1024;
    private final FirmwareReleaseRepository releases;
    private final EntityManager em;

    public FirmwareReleaseService(FirmwareReleaseRepository releases, EntityManager em) {
        this.releases = releases;
        this.em = em;
    }

    public List<ReleaseView> list() {
        return releases.findAllOrderByIdDesc().stream().map(ReleaseView::from).toList();
    }

    @Transactional
    public ReleaseView create(FirmwareTarget target, Short sensorType, long version, String changeNotes,
                              String fileName, byte[] content) {
        if (target.isSensor() ? sensorType == null || sensorType < 0 : sensorType != null) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Для прошивки датчика укажите тип от 0 до 32767");
        }
        if (version < 0 || version > 0xffff_ffffL) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Номер версии должен быть целым числом от 0 до 4294967295");
        }
        if (changeNotes.isBlank() || changeNotes.length() > 4000) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Укажите описание изменений длиной до 4000 символов");
        }
        if (content.length == 0 || content.length > MAX_FILE_BYTES) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Размер файла должен быть от 1 байта до 1 МБ");
        }
        if (fileName.isBlank() || fileName.length() > 255) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Некорректное имя файла");
        }
        boolean exists = sensorType == null
                ? releases.existsByTargetAndSensorTypeIsNullAndVersion(target, version)
                : releases.existsByTargetAndSensorTypeAndVersion(target, sensorType, version);
        if (exists) {
            throw new HttpStatusException(HttpStatus.CONFLICT, "Такая версия уже загружена");
        }

        var release = new FirmwareRelease();
        release.setTarget(target);
        release.setSensorType(sensorType);
        release.setVersion(version);
        release.setChangeNotes(changeNotes.strip());
        release.setFileName(fileName);
        release.setSha256(sha256(content));
        em.persist(release);

        var binary = new FirmwareBinary();
        binary.setReleaseId(release.getId());
        binary.setContent(content);
        em.persist(binary);
        return ReleaseView.from(release);
    }

    @Transactional
    public ReleaseView setAvailability(long id, boolean available) {
        FirmwareRelease release = requireRelease(id);
        if (release.isWithdrawn()) {
            throw new HttpStatusException(HttpStatus.CONFLICT, "Прошивка отозвана");
        }
        release.setPublicAvailable(available);
        return ReleaseView.from(release);
    }

    @Transactional
    public ReleaseView withdraw(long id) {
        FirmwareRelease release = requireRelease(id);
        release.setWithdrawn(true);
        release.setPublicAvailable(false);
        return ReleaseView.from(release);
    }

    @Transactional
    public void delete(long id) {
        FirmwareRelease release = requireRelease(id);
        if (!release.isWithdrawn() && (release.isPublicAvailable() || release.isDispatchPrepared())) {
            throw new HttpStatusException(HttpStatus.CONFLICT,
                    "Удалить можно отозванную прошивку или черновик без отправок на устройства");
        }
        boolean pending = !em.createQuery("SELECT d.token FROM FirmwareDownload d WHERE d.release.id = :id")
                .setParameter("id", id).setMaxResults(1).getResultList().isEmpty();
        if (pending) {
            throw new HttpStatusException(HttpStatus.CONFLICT, "Прошивка ещё используется в пакете обновления");
        }
        em.remove(em.find(FirmwareBinary.class, id));
        em.remove(release);
    }

    FirmwareRelease requireRelease(long id) {
        FirmwareRelease release = em.find(FirmwareRelease.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (release == null) {
            throw new HttpStatusException(HttpStatus.NOT_FOUND, "Прошивка не найдена");
        }
        return release;
    }

    private String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    @Serdeable
    public record ReleaseView(long id, FirmwareTarget target, Short sensorType, long version, String fileName,
                              String sha256, String changeNotes, boolean publicAvailable,
                              boolean withdrawn, boolean canDelete) {
        static ReleaseView from(FirmwareRelease release) {
            return new ReleaseView(release.getId(), release.getTarget(), release.getSensorType(), release.getVersion(),
                    release.getFileName(), release.getSha256(), release.getChangeNotes(), release.isPublicAvailable(),
                    release.isWithdrawn(),
                    release.isWithdrawn() || (!release.isPublicAvailable() && !release.isDispatchPrepared()));
        }
    }
}
