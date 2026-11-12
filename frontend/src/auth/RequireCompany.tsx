import { Navigate, Outlet } from 'react-router'
import { useSession } from './session'

/** Route guard (inside <RequireSession>): the pages below need a current company, otherwise -> /select-company. */
export function RequireCompany() {
  const { me } = useSession()
  if (me.currentCompany === null) return <Navigate to="/select-company" replace />
  return <Outlet />
}
