<template>
  <div class="settings">
    <h1>设置</h1>
    <section v-if="desktop" aria-labelledby="window-title">
      <h2 id="window-title">窗口行为</h2>
      <div class="panel">
        <div v-for="action in windowActions" :key="action.key" class="row">
          <div>
            <h3>{{ action.title }}</h3>
            <p>{{ preferences?.[action.key] ? '继续在后台播放，双击托盘图标恢复。' : action.hint }}</p>
          </div>
          <div class="choices" role="group" :aria-label="action.title">
            <button v-for="choice in [false, true]" :key="String(choice)" type="button"
              :aria-pressed="preferences?.[action.key] === choice" :disabled="!preferences || saving"
              @click="changePreference(action.key, choice)">
              {{ choice ? '收进托盘' : action.label }}
            </button>
          </div>
        </div>
        <p v-if="error" class="error" role="alert">{{ error }} <button @click="loadPreferences">重新读取</button></p>
      </div>
    </section>
    <section aria-labelledby="player-title">
      <h2 id="player-title">播放与外观</h2>
      <div class="panel">
        <div class="row">
          <div>
            <h3>播放音量 · {{ player.isMuted ? '静音' : `${Math.round(player.volume * 100)}%` }}</h3>
            <p>在这台设备上记住音量和静音状态。</p>
          </div>
          <VolumeControl />
        </div>
        <div class="row">
          <h3>界面主题</h3>
          <div class="choices" role="group" aria-label="界面主题">
            <button :aria-pressed="ui.theme === 'light'" @click="ui.theme = 'light'">浅色</button>
            <button :aria-pressed="ui.theme === 'dark'" @click="ui.theme = 'dark'">深色</button>
          </div>
        </div>
      </div>
    </section>
    <section v-if="desktop" aria-labelledby="shortcuts-title">
      <h2 id="shortcuts-title">全局快捷键</h2>
      <div class="panel shortcuts">
        <div class="row"><h3>播放 / 暂停</h3><kbd>Ctrl + Alt + 空格</kbd></div>
        <div class="row"><h3>上一首 / 下一首</h3><kbd>Ctrl + Alt + ← / →</kbd></div>
      </div>
      <button class="exit" @click="quit"><AppIcon name="logout" :size="16" />退出播放器</button>
    </section>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { invoke } from '@tauri-apps/api/core'
import { isDesktopRuntime } from '@/desktop/runtime'
import { usePlayerStore } from '@/stores/playerStore'
import { useUiStore } from '@/stores/uiStore'
import VolumeControl from '@/components/VolumeControl.vue'
import AppIcon from '@/components/base/AppIcon.vue'

const windowActions = [
  { key: 'closeToTray', title: '关闭主窗口时', label: '退出程序', hint: '停止播放，保存进度并退出。' },
  { key: 'minimizeToTray', title: '最小化时', label: '留在任务栏', hint: '保持播放，点击任务栏图标恢复。' },
] as const
type Action = typeof windowActions[number]['key']
type Preferences = Record<Action, boolean>

const desktop = isDesktopRuntime()
const player = usePlayerStore()
const ui = useUiStore()
const preferences = ref<Preferences>()
const saving = ref(false)
const error = ref('')

async function syncPreferences(update: Preferences | null) {
  saving.value = true
  error.value = ''
  try {
    preferences.value = await invoke<Preferences>('desktop_preferences', { update })
  } catch {
    error.value = update ? '保存失败，仍使用原设置。' : '无法读取窗口设置。'
  } finally {
    saving.value = false
  }
}

function loadPreferences() {
  if (desktop) void syncPreferences(null)
}

function changePreference(action: Action, value: boolean) {
  if (!preferences.value || preferences.value[action] === value || saving.value) return
  void syncPreferences({ ...preferences.value, [action]: value })
}

async function quit() {
  try { await invoke('quit_desktop') }
  catch { error.value = '退出请求失败，请从托盘菜单退出。' }
}

onMounted(loadPreferences)
</script>

<style scoped>
.settings { max-width: 852px; margin: 0 auto; padding: 28px 32px 44px; color: var(--color-text-primary); }
h1 { font-size: 25px; font-weight: 700; }
h2 { font-size: 14px; color: var(--color-text-secondary); margin: 22px 0 9px; }
h3 { font-size: 14px; font-weight: 550; }
p { font-size: 12px; margin-top: 4px; color: var(--color-text-secondary); }
.panel { padding: 0 20px; border: 1px solid var(--color-border); border-radius: var(--radius-medium); background: var(--color-bg-content); }
.row { display: flex; justify-content: space-between; align-items: center; gap: 16px; padding: 16px 0; }
.row + .row { border-top: 1px solid var(--color-border); }
.choices { display: flex; padding: 3px; border-radius: 10px; background: var(--color-bg-app); }
.choices button { min-width: 88px; padding: 7px 12px; border-radius: 7px; font-size: 13px; color: var(--color-text-secondary); }
.choices button[aria-pressed='true'] { background: var(--color-bg-content); color: var(--color-primary-hover); font-weight: 600; box-shadow: 0 1px 4px #0001; }
.choices button:disabled { cursor: wait; }
.error { padding-bottom: 12px; }
.error button, .exit:hover { color: var(--color-primary-hover); }
.shortcuts .row { padding: 12px 0; }
kbd { color: var(--color-text-secondary); font: 13px var(--font-mono); }
.exit { display: inline-flex; align-items: center; gap: 7px; margin-top: 20px; padding: 9px 14px; border: 1px solid var(--color-border); border-radius: 8px; background: var(--color-bg-content); font-size: 13px; }
@media (max-width: 600px) {
  .settings { padding: 20px 14px; }
  .row { flex-wrap: wrap; gap: 10px; }
}
</style>
