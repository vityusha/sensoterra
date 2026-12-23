<template>
  <div class="firmware-admin">
    <header class="header-row">
      <RouterLink to="/" class="btn small back-btn" aria-label="Назад">
        <svg class="back-arrow" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"/>
        </svg>
      </RouterLink>
      <h2>Прошивки</h2>
      <HeaderActions />
    </header>

    <form class="release-form" @submit.prevent="upload">
      <label>
        Тип прошивки
        <select v-model="target" required>
          <option v-for="name in targets" :key="name" :value="name.toUpperCase()">{{ name }}</option>
        </select>
      </label>
      <label v-if="sensorTarget">
        Тип датчика
        <input v-model.number="sensorType" type="number" min="0" max="32767" step="1" required>
      </label>
      <label>
        Версия (X.Y.Z)
        <input v-model.trim="version" placeholder="1.2.3" required>
      </label>
      <label>
        Изменения
        <textarea v-model.trim="changeNotes" rows="4" maxlength="4000" required />
      </label>
      <label>
        Файл прошивки (до 1 МБ)
        <input ref="fileInput" type="file" required>
      </label>
      <button class="btn upload-button" :disabled="busy || loading">Загрузить</button>
    </form>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="loading" role="status">Загрузка…</p>
    <ul class="release-list">
      <li v-for="release in releases" :key="release.id">
        <h3>
          {{ targetNames[release.target] }} {{ formatFirmwareVersions({ mainFirmwareVersion: release.version }) }}
          <span v-if="release.sensorType != null"> · Тип датчика {{ release.sensorType }}</span>
        </h3>
        <p>{{ release.fileName }}</p>
        <p class="changes">{{ release.changeNotes }}</p>
        <p class="checksum">SHA-256 {{ release.sha256 }}</p>
        <p v-if="release.withdrawn">Отозвана</p>
        <label v-else>
          <input type="checkbox" :checked="release.publicAvailable" :disabled="busy"
            @change="setAvailability(release, $event)">
          Доступна всем
        </label>
        <div v-if="!release.withdrawn || release.canDelete" class="release-actions">
          <button v-if="!release.withdrawn" type="button" class="btn small" :disabled="busy"
            @click="changeRelease(release, false)">Отозвать</button>
          <button v-if="release.canDelete" type="button" class="btn small" :disabled="busy"
            @click="changeRelease(release, true)">Удалить</button>
        </div>
      </li>
    </ul>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { api } from '../api/auth'
import HeaderActions from '../components/HeaderActions.vue'
import { formatFirmwareVersions } from '../utils/firmware'

const targets = ['ESP_main', 'ESP_sub', 'ESP_sensorB', 'STM_sensorB', 'ESP_sensorA', 'STM_sensorA']
const targetNames = Object.fromEntries(targets.map(name => [name.toUpperCase(), name]))
const target = ref('ESP_MAIN')
const sensorTarget = computed(() => target.value !== 'ESP_MAIN' && target.value !== 'ESP_SUB')
const sensorType = ref('')
const version = ref('')
const changeNotes = ref('')
const fileInput = ref(null)
const releases = ref([])
const busy = ref(false)
const loading = ref(true)
const error = ref('')

onMounted(async () => {
  try {
    const { data } = await api.get('/admin/firmware')
    releases.value = data
  } catch {
    error.value = 'Не удалось загрузить список прошивок'
  } finally {
    loading.value = false
  }
})

async function upload() {
  error.value = ''
  const parts = /^(\d+)\.(\d{1,2})\.(\d{1,2})$/.exec(version.value)
  const code = parts ? Number(parts[1]) * 10000 + Number(parts[2]) * 100 + Number(parts[3]) : NaN
  if (!Number.isInteger(code) || code > 0xffffffff) {
    error.value = 'Укажите версию в формате X.Y.Z. Компоненты Y и Z должны быть от 0 до 99.'
    return
  }
  const file = fileInput.value.files[0]
  if (!file || file.size === 0 || file.size > 1024 * 1024) {
    error.value = 'Выберите файл прошивки размером от 1 байта до 1 МБ.'
    return
  }

  const body = new FormData()
  body.append('target', target.value)
  if (sensorTarget.value) body.append('sensorType', String(sensorType.value))
  body.append('version', String(code))
  body.append('changeNotes', changeNotes.value)
  body.append('file', file)
  busy.value = true
  try {
    const { data } = await api.post('/admin/firmware', body)
    releases.value.unshift(data)
    version.value = ''
    changeNotes.value = ''
    fileInput.value.value = ''
  } catch (e) {
    error.value = e.response?.data?.message || 'Не удалось загрузить прошивку'
  } finally {
    busy.value = false
  }
}

async function setAvailability(release, event) {
  busy.value = true
  error.value = ''
  try {
    const { data } = await api.put(`/admin/firmware/${release.id}/availability`,
      { publicAvailable: event.target.checked })
    release.publicAvailable = data.publicAvailable
    release.canDelete = data.canDelete
  } catch (e) {
    event.target.checked = release.publicAvailable
    error.value = e.response?.data?.message || 'Не удалось изменить доступность'
  } finally {
    busy.value = false
  }
}
async function changeRelease(release, remove) {
  let prompt = 'Отозвать прошивку? Она исчезнет из доступных обновлений. Уже отправленные пакеты останутся в очереди.'
  if (remove) {
    prompt = release.withdrawn
      ? 'Удалить отозванную прошивку и её файл из базы?'
      : 'Удалить файл и запись? Подтвердите, что прошивку ещё не отправляли на устройства.'
  }
  if (!window.confirm(prompt)) return

  busy.value = true
  error.value = ''
  try {
    const url = `/admin/firmware/${release.id}`
    if (remove) {
      await api.delete(url)
      releases.value = releases.value.filter(item => item.id !== release.id)
    } else {
      const { data } = await api.put(`${url}/withdraw`)
      Object.assign(release, data)
    }
  } catch (e) {
    error.value = e.response?.data?.message || (remove ? 'Не удалось удалить прошивку' : 'Не удалось отозвать прошивку')
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.firmware-admin { max-width: 620px; margin: 0 auto; padding: 1rem; }
.header-row { display: flex; align-items: flex-start; gap: 0.75rem; position: sticky; top: 0; z-index: 50; margin: -1rem -1rem 1rem; padding: 1rem; background: var(--bg); }
.header-row h2 { flex: 1; min-width: 0; margin: 0; color: var(--text-strong); }
.release-form, .release-list li { padding: 1rem; background: var(--bg-card); border-radius: 12px; }
.release-form { display: grid; gap: 0.85rem; }
.release-form label { display: grid; gap: 0.3rem; min-width: 0; color: var(--text-muted); font-size: 0.8rem; }
.release-form input, .release-form textarea, .release-form select {
  box-sizing: border-box;
  min-width: 0;
  width: 100%;
  padding: 0.45rem 0.6rem;
  border: 1px solid var(--border);
  border-radius: 6px;
  background: var(--bg);
  color: var(--text);
  font: inherit;
}
.release-form textarea { resize: vertical; }
.release-form input::file-selector-button {
  margin-inline-end: 0.5rem;
  padding: 0.3rem 0.5rem;
  border: 0;
  border-radius: 6px;
  background: var(--bg-primary);
  color: var(--text);
  font: inherit;
  cursor: pointer;
}
.upload-button { justify-self: center; font-weight: 700; }
.release-list { display: grid; gap: 0.75rem; list-style: none; margin: 1rem 0 0; padding: 0; }
.release-list li { min-width: 0; color: var(--text-muted); font-size: 0.8rem; overflow-wrap: anywhere; }
.release-list h3 { margin: 0; color: var(--text-strong); font-size: 0.9rem; }
.release-list p { margin: 0.5rem 0; }
.release-actions { display: flex; flex-wrap: wrap; gap: 0.5rem; margin-top: 0.75rem; }
.changes { white-space: pre-wrap; overflow-wrap: anywhere; }
.checksum { overflow-wrap: anywhere; }
</style>
