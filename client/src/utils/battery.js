export const BATTERY_TYPES = [
  { value: 'ALKALINE', label: 'Alkaline', minVoltageV: 2.0, warningVoltageV: 2.5 },
  { value: 'NI_CD', label: 'Ni-Cd', minVoltageV: 1.8, warningVoltageV: 2.2 },
  { value: 'NI_MH', label: 'Ni-MH', minVoltageV: 1.8, warningVoltageV: 2.2 },
  { value: 'LI_ION', label: 'Li-ion', minVoltageV: 2.5, warningVoltageV: 2.7 },
]

export function batteryTypeInfo(type) {
  return BATTERY_TYPES.find(t => t.value === type) || BATTERY_TYPES[0]
}

export function batteryLabel(type) {
  return batteryTypeInfo(type).label
}

export function batteryMinVoltageV(type) {
  return batteryTypeInfo(type).minVoltageV
}

export function batteryWarningV(type) {
  return batteryTypeInfo(type).warningVoltageV
}

export function fmtBatteryRuntime(ms) {
  const totalMin = Math.max(0, Math.floor(ms / 60000))
  const days = Math.floor(totalMin / 1440)
  const hours = Math.floor((totalMin % 1440) / 60)
  const minutes = totalMin % 60
  if (days) return `${days} дн. ${hours} ч. ${minutes} мин.`
  if (hours) return `${hours} ч. ${minutes} мин.`
  return `${minutes} мин.`
}
