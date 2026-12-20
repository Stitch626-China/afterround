import { createApp } from 'vue'
import '@fontsource-variable/noto-sans-sc/wght.css'
import '@fontsource-variable/noto-serif-sc/wght.css'
import App from './App.vue'
import router from './router'
import './styles/tokens.css'
import './styles/ui.css'
import './styles/datepicker.css'
import './styles/print.css'

createApp(App).use(router).mount('#app')
