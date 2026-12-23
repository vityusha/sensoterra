export function supportsFirmwareUpdates(mainFirmwareVersion) {
  return mainFirmwareVersion >= 30000
}

export function formatFirmwareVersions({ mainFirmwareVersion, subFirmwareVersion } = {}) {
  return [mainFirmwareVersion, subFirmwareVersion]
    .filter(version => version != null)
    .map(version => `${Math.floor(version / 10000)}.${Math.floor(version / 100) % 100}.${version % 100}`)
    .join(' / ')
}
