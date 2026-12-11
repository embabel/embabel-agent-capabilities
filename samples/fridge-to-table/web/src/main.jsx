import { createRoot } from 'react-dom/client'
import { setupIonicReact } from '@ionic/react'
// Ionic's own CSS, as its React starter imports it: the core, its basic styles, the padding utilities and its dark
// palette, which follows the system's light or dark setting
import '@ionic/react/css/core.css'
import '@ionic/react/css/normalize.css'
import '@ionic/react/css/structure.css'
import '@ionic/react/css/typography.css'
import '@ionic/react/css/padding.css'
import '@ionic/react/css/palettes/dark.system.css'
import './app.css'
import App from './App.jsx'

setupIonicReact()
createRoot(document.getElementById('root')).render(<App />)
