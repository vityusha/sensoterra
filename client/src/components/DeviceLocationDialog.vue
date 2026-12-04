<template>
  <DeviceSharingDialog title="Местоположение" kind="location" open @close="$emit('close')">
    <p v-if="loading" role="status">Загрузка…</p>
    <form v-else-if="loaded" class="location-form" @submit.prevent="save">
      <label>Широта
        <input v-model="latitude" placeholder="55.7558" :disabled="saving" />
      </label>
      <label>Долгота
        <input v-model="longitude" placeholder="37.6176" :disabled="saving" />
      </label>
      <label>Координаты действуют с
        <input v-model="effectiveDate" type="date" :disabled="saving" />
      </label>
      <p class="hint">Укажите дату, если устройство уже находилось в первом сохранённом месте. Дата отсчитывается с полуночи по времени вашего устройства. Новые координаты при пустом поле действуют с момента сохранения.</p>
      <p v-if="block" class="hint">Эти координаты используются для всех датчиков блока.</p>
      <div class="location-actions">
        <button type="button" class="btn" :disabled="locating || saving" @click="locate">
          {{ locating ? 'Определение…' : 'Взять текущие координаты' }}
        </button>
        <button type="submit" class="btn save" :disabled="!valid || locating || saving">
          {{ saving ? 'Сохранение…' : 'Сохранить' }}
        </button>
      </div>
    </form>
    <p v-if="error" class="location-error" role="alert">{{ error }}</p>
    <button v-if="!loading && !loaded" type="button" class="btn" @click="load">Повторить</button>
  </DeviceSharingDialog>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { api } from '../api/auth'
import { pushNotification } from '../store/notifications'
import DeviceSharingDialog from './DeviceSharingDialog.vue'

const props = defineProps({ chipId: { type: [Number, String], required: true }, block: Boolean })
const emit = defineEmits(['close', 'saved'])
const latitude = ref('')
const longitude = ref('')
const effectiveDate = ref('')
const savedEffectiveDate = ref('')
const loading = ref(true)
const loaded = ref(false)
const saving = ref(false)
const locating = ref(false)
const error = ref('')
const endpoint = computed(() => `/devices/${props.chipId}/location`)

function coordinate(value) {
  const text = value.trim().replace(',', '.')
  return /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$/.test(text) ? Number(text) : NaN
}

const valid = computed(() => Math.abs(coordinate(latitude.value)) <= 90 && Math.abs(coordinate(longitude.value)) <= 180)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const { data } = await api.get(endpoint.value)
    latitude.value = String(data.latitude ?? '')
    longitude.value = String(data.longitude ?? '')
    if (data.effectiveFrom) {
      const local = new Date(data.effectiveFrom)
      const localDate = new Date(local.getTime() - local.getTimezoneOffset() * 60000)
      effectiveDate.value = localDate.toISOString().slice(0, 10)
      savedEffectiveDate.value = effectiveDate.value
    }
    loaded.value = true
  } catch {
    error.value = 'Не удалось загрузить координаты'
  } finally {
    loading.value = false
  }
}

function locate() {
  error.value = ''
  if (!window.isSecureContext || !navigator.geolocation) {
    error.value = 'Геолокация недоступна. Откройте приложение по HTTPS или введите координаты вручную.'
    return
  }
  locating.value = true
  navigator.geolocation.getCurrentPosition(({ coords }) => {
    latitude.value = coords.latitude.toFixed(5)
    longitude.value = coords.longitude.toFixed(5)
    locating.value = false
  }, () => {
    locating.value = false
    error.value = 'Не удалось определить местоположение. Проверьте разрешение браузера или введите координаты вручную.'
  }, { timeout: 10000 })
}

async function save() {
  if (!valid.value || saving.value || locating.value) return
  saving.value = true
  error.value = ''
  try {
    await api.put(endpoint.value, {
      latitude: coordinate(latitude.value),
      longitude: coordinate(longitude.value),
      effectiveFrom: effectiveDate.value && effectiveDate.value !== savedEffectiveDate.value
        ? new Date(effectiveDate.value + 'T00:00:00').toISOString()
        : null,
    })
    pushNotification('Местоположение сохранено', 'success')
    emit('saved')
    emit('close')
  } catch (e) {
    error.value = e.response?.data?._embedded?.errors?.[0]?.message
      || e.response?.data?.message || 'Не удалось сохранить координаты'
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.location-form, .location-form label { display: grid; gap: 0.5rem; }
.location-form { gap: 0.85rem; }
.location-form input {
  width: 100%;
  padding: 0.5rem;
  border: 1px solid var(--border-soft);
  border-radius: 6px;
  background: var(--bg);
  color: var(--text);
  font-size: 1rem;
}
.location-actions { display: flex; justify-content: center; flex-wrap: wrap; gap: 0.5rem; }
.btn { padding: 0.5rem 0.75rem; border: 1px solid var(--btn-border); border-radius: 6px; color: var(--btn-text); background: var(--btn-bg); cursor: pointer; }
.btn:disabled { opacity: 0.6; cursor: default; }
.hint { color: var(--text-muted); font-size: 0.8rem; }
.location-error { color: var(--danger); margin: 0.5rem 0; }
</style>
