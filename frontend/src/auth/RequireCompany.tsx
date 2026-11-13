import { Navigate, Outlet, useLocation } from 'react-router'
import { returnState } from './returnTo'
import { useSession } from './session'

/** Route guard (inside <RequireSession>): the pages below need a current company, otherwise -> /select-company. */
export function RequireCompany() {
  const { me } = useSession()
  const location = useLocation()
  if (me.currentCompany === null) {
    // the company picker sends the user on to the URL that was asked
    return <Navigate to="/select-company" replace state={returnState(location)} />
  }
  return <Outlet />
}
