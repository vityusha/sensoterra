<template>
  <DeviceSharingDialog title="Проверить обновления" kind="firmware" open @close="$emit('close')">
    <p v-if="loading" role="status"><span class="loading-label">Загрузка…</span></p>
    <p v-if="error" role="alert">{{ error }}</p>
    <button v-if="loadFailed" type="button" class="btn small" @click="load">Повторить</button>
    <p v-if="!loading && !error && !offers.length">Новых прошивок нет.</p>

    <form v-if="offers.length" class="updates" @submit.prevent="queue">
      <section v-for="offer in offers" :key="offer.release.id">
        <label>
          <input v-if="canControl" v-model="selected" type="checkbox" :value="offer.release.id" :disabled="busy || sent">
          {{ offer.release.target }}<span v-if="offer.release.sensorType != null"> · Тип {{ offer.release.sensorType }}</span>
          <span> {{ formatVersion(offer.currentVersion) }} → {{ formatVersion(offer.release.version) }}</span>
        </label>
        <span v-if="!offer.release.publicAvailable"> · Закрытая прошивка</span>
        <details>
          <summary>Изменения</summary>
          <ul>
            <li v-for="release in offer.history" :key="release.id">
              <strong>{{ formatVersion(release.version) }}</strong>
              <p class="changes">{{ release.changeNotes }}</p>
            </li>
          </ul>
        </details>
      </section>
      <label v-if="canControl && matchingPeers.length">
        <input v-model="allDevices" type="checkbox" :disabled="busy || sent">
        Обновить мои остальные совместимые устройства ({{ matchingPeers.length }})
      </label>
      <button v-if="canControl && !sent" type="submit" class="btn"
        :disabled="busy || selected.length === 0">Отправить обновление</button>
    </form>

    <ul v-if="results.length" aria-live="polite">
      <li v-for="result in results" :key="result.deviceId">
        {{ result.deviceId }} · {{ result.queued ? 'Пакет отправлен, ожидается скачивание' : result.error }}
      </li>
    </ul>
  </DeviceSharingDialog>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { api } from '../api/auth'
import { formatFirmwareVersions } from '../utils/firmware'
import DeviceSharingDialog from './DeviceSharingDialog.vue'

const props = defineProps({ chipId: { type: [Number, String], required: true } })
defineEmits(['close'])
const offers = ref([])
const peers = ref([])
const selected = ref([])
const allDevices = ref(false)
const canControl = ref(false)
const loading = ref(true)
const loadFailed = ref(false)
const busy = ref(false)
const sent = ref(false)
const error = ref('')
const results = ref([])
const endpoint = `/devices/${props.chipId}/firmware`
const matchingPeers = computed(() => peers.value.filter(peer => peer.releaseIds.some(id => selected.value.includes(id))))
const formatVersion = version => formatFirmwareVersions({ mainFirmwareVersion: version })

onMounted(load)

async function load() {
  loading.value = true
  loadFailed.value = false
  error.value = ''
  try {
    const { data } = await api.get(endpoint, { timeout: 8000 })
    offers.value = data.offers ?? []
    peers.value = data.peers ?? []
    canControl.value = data.canControl
  } catch (e) {
    loadFailed.value = true
    error.value = e.response?.data?.message || 'Не удалось проверить обновления. Проверьте связь с сервисом.'
  } finally {
    loading.value = false
  }
}

async function queue() {
  busy.value = true
  error.value = ''
  try {
    const { data } = await api.post(endpoint, {
      releaseIds: selected.value,
      allDevices: matchingPeers.value.length > 0 && allDevices.value,
    })
    results.value = data
    sent.value = data.every(result => result.queued)
  } catch (e) {
    error.value = e.response?.data?.message || 'Не удалось отправить обновление'
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.updates { display: grid; gap: 0.75rem; }
.updates section { border-bottom: 1px solid var(--border-soft); padding-bottom: 0.5rem; }
.updates details { margin-top: 0.35rem; }
.changes { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
