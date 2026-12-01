<template>
  <div class="picker">
    <div class="palette" tabindex="0" role="group"
      aria-label="Насыщенность и яркость. Для выбора используйте клавиши со стрелками."
      :style="{ backgroundColor: `hsl(${hue} 100% 50%)` }"
      @pointerdown="startDrag" @pointermove="moveDrag" @keydown="moveWithKeys">
      <span class="marker" :style="{ left: `${saturation * 100}%`, top: `${(1 - brightness) * 100}%` }" />
    </div>
    <label>Оттенок <input v-model.number="hue" type="range" min="0" max="359" @input="hexDraft = null" /></label>
    <label>HEX <input :value="hexDraft ?? color" maxlength="7" spellcheck="false"
      @input="hexDraft = $event.target.value" /></label>
    <div class="actions">
      <button type="button" @click="$emit('cancel')">Отмена</button>
      <button type="button" :disabled="!validColor" @click="$emit('apply', validColor)">Применить</button>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'

const props = defineProps({ initialColor: { type: String, required: true } })
defineEmits(['apply', 'cancel'])

const rgb = props.initialColor.slice(1).match(/../g).map(channel => parseInt(channel, 16) / 255)
const [red, green, blue] = rgb
const max = Math.max(...rgb)
const delta = max - Math.min(...rgb)
let sector = 0
if (delta) {
  if (max === red) sector = (green - blue) / delta
  else if (max === green) sector = 2 + (blue - red) / delta
  else sector = 4 + (red - green) / delta
}
const hue = ref(Math.round((sector * 60 + 360) % 360) % 360)
const saturation = ref(max ? delta / max : 0)
const brightness = ref(max)
const hexDraft = ref(props.initialColor)

const color = computed(() => {
  const chroma = brightness.value * saturation.value
  const sector = hue.value / 60
  const middle = chroma * (1 - Math.abs(sector % 2 - 1))
  const channels = [[chroma, middle, 0], [middle, chroma, 0], [0, chroma, middle],
    [0, middle, chroma], [middle, 0, chroma], [chroma, 0, middle]][Math.floor(sector)]
  return '#' + channels.map(channel => Math.round((channel + brightness.value - chroma) * 255)
    .toString(16).padStart(2, '0')).join('')
})
const validColor = computed(() => {
  const candidate = (hexDraft.value ?? color.value).trim().replace(/^#/, '')
  return /^[0-9a-f]{6}$/i.test(candidate) ? '#' + candidate : null
})

const clamp = value => Math.max(0, Math.min(1, value))
function setFromPointer(event) {
  const rect = event.currentTarget.getBoundingClientRect()
  saturation.value = clamp((event.clientX - rect.left) / rect.width)
  brightness.value = clamp(1 - (event.clientY - rect.top) / rect.height)
  hexDraft.value = null
}
function startDrag(event) {
  event.currentTarget.setPointerCapture(event.pointerId)
  setFromPointer(event)
}
function moveDrag(event) {
  if (event.currentTarget.hasPointerCapture(event.pointerId)) setFromPointer(event)
}
function moveWithKeys(event) {
  const steps = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, 1], ArrowDown: [0, -1] }
  const step = steps[event.key]
  if (!step) return
  event.preventDefault()
  saturation.value = clamp(saturation.value + step[0] * 0.02)
  brightness.value = clamp(brightness.value + step[1] * 0.02)
  hexDraft.value = null
}
</script>

<style scoped>
.picker { display: grid; gap: 0.75rem; width: min(100%, 16rem); margin-block: 0.75rem; }
.palette {
  position: relative; aspect-ratio: 1; border-radius: 6px; touch-action: none; cursor: crosshair;
  background-image: linear-gradient(transparent, #000), linear-gradient(to right, #fff, transparent);
}
.marker { position: absolute; width: 14px; height: 14px; border: 2px solid white; box-shadow: 0 0 0 1px black; border-radius: 50%; transform: translate(-50%, -50%); pointer-events: none; }
label { display: flex; align-items: center; gap: 0.6rem; color: var(--text); }
input { min-width: 0; flex: 1; }
input:not([type="range"]), button { padding: 0.45rem 0.65rem; background: var(--btn-bg); color: var(--btn-text); border: 1px solid var(--btn-border); border-radius: 6px; }
.actions { display: flex; justify-content: flex-end; gap: 0.5rem; }
button:disabled { opacity: 0.55; }
</style>
