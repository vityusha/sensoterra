<template>
  <ToastHost />
  <router-view v-if="!auth.loading" />
  <main v-else class="startup" :class="{ 'startup-loading': !startupWarning }">
    <section class="startup-notice" :class="{ 'startup-warning': startupWarning }">
      <h1 role="status">
        <template v-if="startupWarning">{{ startupWarning }}</template>
        <span v-else class="loading-label">Загрузка…</span>
      </h1>
      <p>Для настройки блока или автономного датчика подключитесь к его сети Wi-Fi.</p>
      <a class="btn startup-ap-link" href="http://192.168.4.1" target="_blank" rel="noopener noreferrer">
        Настройка в AP режиме
      </a>
    </section>
  </main>
  <PageScrollButtons />
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { auth, loadUser } from './store/auth'
import ToastHost from './components/ToastHost.vue'
import PageScrollButtons from './components/PageScrollButtons.vue'
import { applyTheme } from './store/settings'

let vvFrame = 0
const startupWarning = ref('')
let startupTimer
let startupChecking = false
let disposed = false

async function hasInternetConnection() {
  if (!navigator.onLine) return false

  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), 2500)
  try {
    await fetch('https://www.google.com/generate_204', {
      mode: 'no-cors',
      cache: 'no-store',
      credentials: 'omit',
      referrerPolicy: 'no-referrer',
      signal: controller.signal
    })
    return true
  } catch {
    return false
  } finally {
    clearTimeout(timeout)
  }
}

async function initialize() {
  if (disposed || startupChecking || !auth.loading) return
  clearTimeout(startupTimer)
  startupChecking = true
  const ready = await loadUser()
  const online = !ready && !disposed ? await hasInternetConnection() : false
  startupChecking = false
  if (disposed || ready) return
  startupWarning.value = online ? 'Сервис пока недоступен' : 'Проверьте подключение к интернету'
  startupTimer = setTimeout(initialize, 3000)
}

// iOS Safari pans the visual viewport (instead of just scrolling) when the soft
// keyboard opens, so sticky headers stay pinned to the layout viewport above the
// visible area. Track the visual viewport offset and let the headers follow it.
function syncVisualViewport() {
  if (vvFrame) return
  vvFrame = requestAnimationFrame(() => {
    vvFrame = 0
    const vv = window.visualViewport
    // Only compensate when the soft keyboard is open (not while pinch-zooming).
    const keyboardOpen = vv && vv.scale === 1 && vv.height < window.innerHeight - 100
    const top = keyboardOpen ? Math.max(0, vv.offsetTop) : 0
    document.documentElement.style.setProperty('--vv-offset-top', `${top}px`)
  })
}

function onFocusOut() {
  setTimeout(syncVisualViewport, 150)
}

onMounted(() => {
  applyTheme()
  window.visualViewport?.addEventListener('resize', syncVisualViewport)
  window.visualViewport?.addEventListener('scroll', syncVisualViewport)
  window.addEventListener('resize', syncVisualViewport)
  document.addEventListener('focusout', onFocusOut)
  syncVisualViewport()
  window.addEventListener('online', initialize)
  void initialize()
})

onUnmounted(() => {
  disposed = true
  clearTimeout(startupTimer)
  window.removeEventListener('online', initialize)
  window.visualViewport?.removeEventListener('resize', syncVisualViewport)
  window.visualViewport?.removeEventListener('scroll', syncVisualViewport)
  window.removeEventListener('resize', syncVisualViewport)
  document.removeEventListener('focusout', onFocusOut)
  if (vvFrame) cancelAnimationFrame(vvFrame)
})
</script>

<style>
* { margin: 0; padding: 0; box-sizing: border-box; }
html {
  overflow-x: hidden;
  overflow-x: clip;
}
body {
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
  background: var(--bg);
  color: var(--text);
  min-height: 100vh;
  overflow-x: hidden;
  overflow-x: clip;
  -webkit-text-size-adjust: 100%;
  transition: background 0.2s, color 0.2s;
}

:root {
  color-scheme: dark;
  --bg: #00374a;
  --bg-soft: #242444;
  --bg-card: #2c2c3e;
  --bg-primary: #3a3a50;
  --bg-accent: #5c1a1a;
  --relay-off-bg: var(--bg-accent);
  --relay-off-text: var(--text);
  --bg-active: #1a3b5c;
  --text: #eee;
  --text-strong: #e0e0e0;
  --text-sub: #d4d4d4;
  --text-muted: #cfcfcf;
  --text-dim: #bdbdbd;
  --text-faint: #a8a8a8;
  --on-accent: #ffdddd;
  --border: #555;
  --border-soft: #444;
  --link: #4dabf7;
  --danger: #e74c3c;
  --success: #2ecc71;
  --accent: #3498db;
  --warn: #f39c12;
  --tag-bg: #0d2b3b;
  --tag-text: #8ab4d0;
  --tag-bg-ok: #0d3b1e;
  --tag-text-ok: #7fd0a0;
  --banner-bg: #12314f;
  --banner-text: #a8d8ff;
  --banner-border: #1f4d7a;
  --divider: #3a3a52;
  --muted-fg: #b6b6cc;
  --chart-grid: #2a2a3e;
  --card-shadow: none;
  --btn-bg: #3a3a50;
  --btn-bg-hover: #4a4a66;
  --btn-border: #5b5b85;
  --btn-text: #f2f2f8;
  --btn-disabled-bg: #33334a;
  --btn-disabled-border: #43435c;
  --btn-disabled-text: #8a8a9e;
  --save-bg: #b7e4c7;
  --save-bg-hover: #a3d9b5;
  --save-text: #0b3d20;
  --save-border: #7fc99a;
}

[data-theme="light"] {
  color-scheme: light;
  --bg: #f7f7f7;
  --bg-soft: #f0f0f5;
  --bg-card: #ffffff;
  --bg-primary: #e6e6ec;
  --bg-accent: #f6dada;
  --relay-off-bg: #ff8c82;
  --relay-off-text: #ffffff;
  --bg-active: #d3e6f6;
  --text: #1a1a1a;
  --text-strong: #222222;
  --text-sub: #333333;
  --text-muted: #3a3a3a;
  --text-dim: #454545;
  --text-faint: #575757;
  --on-accent: #7a1010;
  --border: #d0d0d0;
  --border-soft: #c6c6c6;
  --link: #1971c2;
  --danger: #c92a2a;
  --success: #2f9e44;
  --accent: #1c7ed6;
  --warn: #e67700;
  --tag-bg: #d6ebf7;
  --tag-text: #1864ab;
  --tag-bg-ok: #d3f3dd;
  --tag-text-ok: #2b8a3e;
  --banner-bg: #d3e6f6;
  --banner-text: #1864ab;
  --banner-border: #90c2e6;
  --divider: #c0c0c8;
  --muted-fg: #454553;
  --chart-grid: #e0e0e6;
  --card-shadow: 0 1px 3px rgba(0,0,0,0.08), 0 0 0 1px rgba(0,0,0,0.05);
  --btn-bg: #e6e6ec;
  --btn-bg-hover: #d8d8e2;
  --btn-border: #c0c0c8;
  --btn-text: #222222;
  --btn-disabled-bg: #eeeef2;
  --btn-disabled-border: #dcdce2;
  --btn-disabled-text: #999;
  --save-bg: #d8f3dc;
  --save-bg-hover: #c3ebca;
  --save-text: #14532d;
  --save-border: #8fd6a5;
}

/* Keep sticky page headers at the top of the visual viewport on iOS. */
.header-row,
.page-header { transform: translateY(var(--vv-offset-top, 0px)); }
.header-row h2,
.header-top h2 { min-width: 0; overflow-wrap: anywhere; }
.header-row > button,
.header-row > .header-actions,
.header-top > button,
.header-top > .header-actions { align-self: flex-start; }

.device-id { color: var(--text-dim); font-size: 0.8rem; margin: -0.5rem 0 1rem; }

canvas, img, svg { max-width: 100%; }

/* Safari рисует нативный color input овалом; задаём прямоугольник во всех браузерах. */
input, textarea { caret-color: currentColor; }

input[type='color'] {
  appearance: none;
  -webkit-appearance: none;
  width: 3.2rem;
  height: 1.8rem;
  padding: 2px;
  border: 1px solid var(--border-soft);
  border-radius: 6px;
  background: var(--bg);
  cursor: pointer;
  overflow: hidden;
}
input[type='color']::-webkit-color-swatch-wrapper { padding: 0; }
input[type='color']::-webkit-color-swatch { border: none; border-radius: 4px; }
input[type='color']::-moz-color-swatch { border: none; border-radius: 4px; }

/* Все чекбоксы — переключатели того же вида, что «Активация» в настройках канала. */
input[type='checkbox'] {
  appearance: none;
  -webkit-appearance: none;
  width: 3rem;
  height: 1.5rem;
  flex: none;
  position: relative;
  border: 1px solid var(--border-soft);
  border-radius: 999px;
  background: var(--bg);
  cursor: pointer;
  vertical-align: middle;
  transition: background 0.2s, border-color 0.2s;
}
input[type='checkbox']::before {
  content: '';
  position: absolute;
  top: 2px;
  left: 2px;
  width: calc(1.5rem - 6px);
  height: calc(1.5rem - 6px);
  border-radius: 50%;
  background: var(--text-dim);
  transition: left 0.2s, background 0.2s;
}
input[type='checkbox']:checked {
  background: var(--tag-bg-ok);
  border-color: var(--success);
}
input[type='checkbox']:checked::before {
  left: calc(3rem - 1.5rem + 2px);
  background: var(--success);
}
input[type='checkbox']:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}
input[type='checkbox']:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
label:has(> input[type='checkbox']) {
  display: inline-flex;
  align-items: center;
  gap: 0.5rem;
  cursor: pointer;
}

.modal-close { width: 2rem; height: 2rem; padding: 0; border: none; border-radius: 50%; background: transparent; color: var(--text-dim); font-size: 1rem; cursor: pointer; }
.modal-close:hover { background: var(--bg-primary); color: var(--text); }
.pct-color {
  position: absolute;
  inset: 10px 0.35rem 10px auto;
  width: 0.55rem;
  border: 1px solid #fff;
  border-radius: 2px;
}
[data-theme="light"] .pct-color {
  border-color: #454545;
}
.loading-label {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: grid;
  place-items: center;
  padding-top: 5.25rem;
  color: var(--text-strong);
  pointer-events: none;
}
.loading-label::before {
  content: '';
  position: absolute;
  inset: calc(50% - 1.5rem) auto auto calc(50% - 1.5rem);
  width: 3rem;
  height: 3rem;
  border: 4px solid transparent;
  border-top-color: var(--accent);
  border-right-color: var(--accent);
  border-radius: 50%;
  animation: loading-spin 0.8s linear infinite;
}
@keyframes loading-spin { to { transform: rotate(1turn); } }
@media (prefers-reduced-motion: reduce) {
  .loading-label::before { animation: none; }
}
.startup {
  min-height: 100dvh;
  display: grid;
  place-items: center;
  padding: 1rem;
}
.startup-loading { grid-template-rows: 1fr 1fr; }
.startup-loading .startup-notice {
  grid-row: 2;
  align-self: start;
  margin-top: 4rem;
}
.startup-notice {
  max-width: 26rem;
  background: var(--bg-card);
  border: 1px solid var(--border-soft);
  border-radius: 12px;
  padding: 1.25rem;
  text-align: center;
}
.startup-notice.startup-warning { border-color: var(--warn); }
.startup-notice h1 { font-size: 1.15rem; }
.startup-notice p { margin: 0.75rem 0; color: var(--text-muted); }
.startup-ap-link { display: inline-flex; align-items: center; min-height: 2.75rem; text-decoration: none; }
#app:has(.save-bar) { --save-bar-height: 4rem; }
.save-page { display: flex; flex-direction: column; min-height: 100dvh; }
.save-bar {
  position: sticky;
  bottom: 0;
  z-index: 39;
  display: flex;
  align-items: center;
  justify-content: center;
  margin: auto -1rem -1rem;
  min-height: calc(var(--save-bar-height) + env(safe-area-inset-bottom, 0px));
  padding: 0.65rem 1rem calc(0.65rem + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--border-soft);
  background: var(--bg);
}
.save-bar .save { min-width: 8rem; min-height: 2.5rem; }
:is(.sensor-settings, .relay-settings) > .save-bar {
  position: fixed;
  inset-inline: 0;
  max-width: 600px;
  margin: 0 auto;
}
:is(.sensor-settings, .relay-settings):has(> .save-bar)::after {
  content: '';
  flex: 0 0 calc(var(--save-bar-height) + env(safe-area-inset-bottom, 0px));
}
.btn.btn.save { background: var(--save-bg); color: var(--save-text); border-color: var(--save-border); font-weight: 700; }
.btn.btn.save:hover:not(:disabled) { background: var(--save-bg-hover); border-color: var(--save-border); }
.btn.btn.save:disabled { background: var(--save-bg); color: var(--save-text); border-color: var(--save-border); opacity: 0.55; cursor: not-allowed; }
.back-arrow { display: inline-block; width: 1.5rem; height: 1.5rem; fill: currentColor; vertical-align: middle; }
.btn.btn.back-btn { background: var(--btn-bg-hover); border: 1px solid var(--btn-border); color: var(--btn-text); }
.btn.btn.back-btn:hover:not(:disabled) { background: var(--btn-bg); border-color: var(--btn-border); }

/* Телефон: кнопки и поля крупнее, шрифт в полях 1rem — иначе iOS зумит при фокусе. */
@media (hover: none) {
  button { min-height: 2.4rem; min-width: 2.4rem; }
  input:not([type='checkbox']):not([type='radio']):not([type='range']), select, textarea {
    min-height: 2.4rem;
    font-size: 1rem;
  }
}

/* Узкий экран: длинные имена и chipId переносятся, а не растягивают карточку. */
@media (max-width: 480px) {
  .device-name, .device-chip, .relay-name, .user-name, .field-value, .t-item {
    overflow-wrap: anywhere;
  }
}
</style>
