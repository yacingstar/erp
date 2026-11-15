/**
 * The user-management endpoints (backend platform.users: UserController, RoleController, PlanController), all
 * behind platform.users.manage (the plan usage also with platform.settings.edit).
 */
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import type { Language } from '../i18n'
import { createCrud } from '../crud/createCrud'

export interface UserAccess {
  id: number
  companyId: number
  companyName: string
  /** null = all the depots of the company */
  depotId: number | null
  depotCode: string | null
  depotName: string | null
  roleId: number
  roleName: string
}

export interface UserListItem {
  id: number
  fullName: string
  phone: string | null
  email: string | null
  language: Language
  owner: boolean
  active: boolean
  locked: boolean
  mustChangePassword: boolean
  lastLoginAt: string | null
  /** the current manager may change identity / password / active */
  manageable: boolean
  accesses: UserAccess[]
}

export interface UserDetail extends UserListItem {
  lockedUntil: string | null
  createdAt: string
  updatedAt: string
  /** this is the logged-in manager */
  self: boolean
}

export interface UserRequest {
  fullName: string
  phone: string | null
  email: string | null
  language: Language
  owner: boolean
}

export interface CreatedUser {
  user: UserDetail
  /** shown ONCE */
  temporaryPassword: string
}

export interface AccessRequest {
  companyId: number
  depotId: number | null
  roleId: number
}

export interface UserOptions {
  companies: { id: number; name: string; depots: { id: number; code: string; name: string }[] }[]
  roles: { id: number; name: string; system: boolean; permissions: string[] }[]
}

export interface Role {
  id: number
  name: string
  system: boolean
  systemCode: string | null
  active: boolean
  permissions: string[]
  userCount: number
  updatedAt: string
}

export interface RoleRequest {
  name: string
  permissions: string[]
}

export interface PermissionGroup {
  group: string
  permissions: { code: string; descriptionFr: string; descriptionAr: string }[]
}

export interface Usage {
  current: number
  /** null = unlimited */
  max: number | null
}

export interface PlanUsage {
  plan: string
  users: Usage
  depots: Usage
}

export const USERS_KEY = ['settings', 'users'] as const
export const ROLES_KEY = ['settings', 'roles'] as const
export const PLAN_KEY = ['settings', 'plan'] as const

/** list (status=active|archived|all, q, companyId), detail, create, update — the shared CRUD pattern. */
export const users = createCrud<UserListItem, UserDetail, UserRequest>({ key: USERS_KEY, basePath: '/settings/users' })

export const roles = createCrud<Role, Role, RoleRequest>({ key: ROLES_KEY, basePath: '/settings/roles' })

export const usersApi = {
  /** answers {user, temporaryPassword} (not the plain detail of createCrud) */
  create: (body: UserRequest) => api.post<CreatedUser>('/settings/users', body),
  deactivate: (id: number) => api.post<UserDetail>(`/settings/users/${id}/deactivate`),
  reactivate: (id: number) => api.post<UserDetail>(`/settings/users/${id}/reactivate`),
  resetPassword: (id: number) => api.post<{ temporaryPassword: string }>(`/settings/users/${id}/reset-password`),
  unlock: (id: number) => api.post<UserDetail>(`/settings/users/${id}/unlock`),
  addAccess: (id: number, body: AccessRequest) => api.post<UserDetail>(`/settings/users/${id}/accesses`, body),
  updateAccess: (id: number, accessId: number, body: AccessRequest) =>
    api.put<UserDetail>(`/settings/users/${id}/accesses/${accessId}`, body),
  removeAccess: (id: number, accessId: number) => api.delete<UserDetail>(`/settings/users/${id}/accesses/${accessId}`),
  options: (signal?: AbortSignal) => api.get<UserOptions>('/settings/users/options', { signal }),
  permissions: (signal?: AbortSignal) => api.get<PermissionGroup[]>('/settings/roles/permissions', { signal }),
  plan: (signal?: AbortSignal) => api.get<PlanUsage>('/settings/plan', { signal }),
}

export function useUserOptions(enabled = true) {
  return useQuery({
    queryKey: [...USERS_KEY, 'options'],
    queryFn: ({ signal }) => usersApi.options(signal),
    enabled,
  })
}

export function usePermissionCatalogue() {
  return useQuery({
    queryKey: [...ROLES_KEY, 'catalogue'],
    queryFn: ({ signal }) => usersApi.permissions(signal),
    staleTime: Infinity, // fixed in Java: changes only with a new release
  })
}

/** "Utilisateurs : 4 / 5", "Dépôts : 2 / 3" (refreshed with every change of users / depots). */
export function usePlanUsage() {
  return useQuery({
    queryKey: PLAN_KEY,
    queryFn: ({ signal }) => usersApi.plan(signal),
  })
}
