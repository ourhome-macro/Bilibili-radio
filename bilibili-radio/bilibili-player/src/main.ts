import { createApp } from 'vue'
import './styles/tokens.css'
import './styles/global.css'

async function bootstrap() {
  if (window.location.hash === '#/desktop-lyrics') {
    const { default: overlay } = await import('./views/DesktopLyricsOverlayView.vue')
    createApp(overlay).mount('#app')
    return
  }

  const [{ createPinia }, { default: App }, { default: router }] = await Promise.all([
    import('pinia'), import('./App.vue'), import('./router'),
  ])
  const app = createApp(App)
  const pinia = createPinia()

  app.use(pinia)
  app.use(router)
  await router.isReady()
  app.mount('#app')
}

void bootstrap()
