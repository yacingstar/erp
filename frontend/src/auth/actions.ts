/**
 * The actions that change the session, as TanStack Query mutations (they give `isPending` for the button
 * spinner and `error` for the message). Each one stores the new `me` in the cache, so every screen updates.
 */
import { useMutation, useQueryClient } from '@tanstack/react-query'
import * as authApi from '../api/auth'
import { changeLanguage, currentLanguage, type Language } from '../i18n'
import { ME_KEY, resetSessionData } from './session'

export function useLogin() {
  const queryClient = useQueryClient()
  return useMutation({
    // the login page language is sent too: it becomes the user's language (see the backend, prompt 13)
    mutationFn: (values: { login: string; password: string }) =>
      authApi.login(values.login, values.password, currentLanguage()),
    onSuccess: (me) => resetSessionData(queryClient, me),
  })
}

export function useLogout() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: authApi.logout,
    // even if the call failed (server down...), forget the user on this side
    onSettled: () => resetSessionData(queryClient, null),
  })
}

/** Picks / switches the company. Every cached answer of the previous company is thrown away. */
export function useSelectCompany() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: authApi.selectCompany,
    onSuccess: (me) => resetSessionData(queryClient, me),
  })
}

export function useChangePassword() {
  return useMutation({
    mutationFn: (values: { currentPassword: string; newPassword: string }) =>
      authApi.changePassword(values.currentPassword, values.newPassword),
  })
}

/**
 * Switches the interface language at once; when someone is logged in, also saves it as their language
 * (PUT /api/auth/me/language), so it follows them to their next login on any computer.
 */
export function useSwitchLanguage() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (language: Language) => {
      await changeLanguage(language)
      if (queryClient.getQueryData(ME_KEY)) {
        queryClient.setQueryData(ME_KEY, await authApi.saveMyLanguage(language))
      }
    },
  })
}
