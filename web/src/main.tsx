import './lib/zodMessages'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import { reloadOnWorkerTakeover } from './features/sync/bundleUpdate'
import './index.css'

// `registerType: 'autoUpdate'` in vite.config.ts only takes effect for an app that imports
// `virtual:pwa-register`, and this one does not — the generated registerSW.js is a bare
// `register()` call. Without this the configured intent is inert: a new worker installs, claims
// the page, and the tab goes on running the bundle it already parsed. Armed before the first
// render so a takeover during startup is caught too.
reloadOnWorkerTakeover()

const root = document.getElementById('root')
if (!root) throw new Error('index.html must contain #root')

createRoot(root).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
