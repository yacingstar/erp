import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import './i18n' // first: sets the language, <html lang dir> and the dayjs locale
import App from './App.tsx'
import { setUnauthorizedHandler } from './api/client'
import { returnState } from './auth/returnTo'
import { resetSessionData } from './auth/session'
import { queryClient } from './queryClient'
import { router } from './router'

// A 401 anywhere = the session is gone (expired, logged out elsewhere, user deactivated...):
// forget the user and the cached data, and go to the login page (which sends the user back to this page after
// the next login, if it is an /app page).
setUnauthorizedHandler(() => {
  resetSessionData(queryClient, null)
  const { location } = router.state
  if (location.pathname !== '/login') {
    void router.navigate('/login', { replace: true, state: returnState(location) })
  }
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
