package ru.sensoterra.server.service;

import io.micronaut.http.HttpStatus;
import io.micronaut.http.exceptions.HttpStatusException;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import ru.sensoterra.server.entity.Device;
import ru.sensoterra.server.entity.FirmwareBinary;
import ru.sensoterra.server.entity.FirmwareDispatch;
import ru.sensoterra.server.entity.FirmwareDownload;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Singleton
public class FirmwareDispatchStore {
    private final EntityManager em;
    private final FirmwareReleaseService releases;

    public FirmwareDispatchStore(EntityManager em, FirmwareReleaseService releases) {
        this.em = em;
        this.releases = releases;
    }

    @Transactional
    public List<DownloadLink> prepare(long deviceId, Set<Long> releaseIds) {
        em.find(Device.class, deviceId, LockModeType.PESSIMISTIC_WRITE);
        var selected = releaseIds.stream().sorted().map(releases::requireRelease).toList();
        if (selected.stream().anyMatch(release -> release.isWithdrawn())) {
            throw new HttpStatusException(HttpStatus.CONFLICT, "Пакет содержит отозванную прошивку");
        }
        FirmwareDispatch dispatch = em.find(FirmwareDispatch.class, deviceId);
        if (dispatch != null) {
            var pending = em.createQuery("""
                    SELECT d FROM FirmwareDownload d JOIN FETCH d.release
                    WHERE d.dispatch.deviceId = :deviceId
                    """, FirmwareDownload.class).setParameter("deviceId", deviceId).getResultList();
            if (!pending.stream().map(download -> download.getRelease().getId()).collect(Collectors.toSet())
                    .equals(releaseIds)) {
                throw new HttpStatusException(HttpStatus.CONFLICT, "Устройство ещё скачивает предыдущий пакет");
            }
            return pending.stream().map(DownloadLink::from).toList();
        }

        dispatch = new FirmwareDispatch();
        dispatch.setDeviceId(deviceId);
        em.persist(dispatch);
        var result = new java.util.ArrayList<DownloadLink>();
        for (var release : selected) {
            release.setDispatchPrepared(true);
            var download = new FirmwareDownload();
            download.setToken(UUID.randomUUID());
            download.setDispatch(dispatch);
            download.setRelease(release);
            em.persist(download);
            result.add(DownloadLink.from(download));
        }
        return result;
    }

    @Transactional
    public void complete(long deviceId) {
        em.createQuery("DELETE FROM FirmwareDownload d WHERE d.dispatch.deviceId = :id")
                .setParameter("id", deviceId).executeUpdate();
        em.createQuery("DELETE FROM FirmwareDispatch d WHERE d.deviceId = :id")
                .setParameter("id", deviceId).executeUpdate();
    }

    @Transactional
    public byte[] download(UUID token) {
        var grant = em.find(FirmwareDownload.class, token);
        if (grant == null) {
            throw new HttpStatusException(HttpStatus.NOT_FOUND, "Прошивка не найдена");
        }
        return em.find(FirmwareBinary.class, grant.getRelease().getId()).getContent();
    }

    public record DownloadLink(UUID token, FirmwareReleaseService.ReleaseView release) {
        static DownloadLink from(FirmwareDownload grant) {
            return new DownloadLink(grant.getToken(), FirmwareReleaseService.ReleaseView.from(grant.getRelease()));
        }
    }
}
