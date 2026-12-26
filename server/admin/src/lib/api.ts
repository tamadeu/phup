import { QueryClient, useMutation, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string
  ) {
    super(message)
  }
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response
  try {
    response = await fetch(`/v1/admin${path}`, {
      method,
      headers: body === undefined ? {} : { "content-type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, "Sem conexão com o servidor.")
  }
  const text = await response.text()
  let data: unknown
  try {
    data = text ? JSON.parse(text) : undefined
  } catch {
    data = undefined
  }
  if (!response.ok) {
    const message = (data as { message?: string } | undefined)?.message
    throw new ApiError(response.status, message ?? "Algo deu errado. Tente de novo.")
  }
  return data as T
}

export const get = <T>(path: string) => request<T>("GET", path)
export const post = <T = void>(path: string, body: unknown = {}) => request<T>("POST", path, body)

export const queries = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 15_000,
      // Insistir não resolve um pedido recusado.
      retry: (count, error) => !(error instanceof ApiError && error.status >= 400 && error.status < 500) && count < 2,
    },
  },
})

/** Uma ação que muda algo: avisa como acabou e atualiza o que está na tela. */
export function useAction<T = void>(run: (input: T) => Promise<unknown>, done: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => toast.success(done),
    onError: (error) => toast.error(error.message),
    onSettled: () => client.invalidateQueries(),
  })
}

export type Page<T> = { items: T[]; total: number; per_page: number }

export type Overview = {
  totals: {
    accounts: number
    new_week: number
    new_previous_week: number
    suspended: number
    active_day: number
    active_week: number
    active_month: number
    groups: number
    reports_open: number
    reports_child_safety: number
    storage: number
  }
  online: number
  days: { day: string; signups: number; active: number | null }[]
  reasons: { reason: string; total: number }[]
}

export type Account = {
  id: string
  name: string | null
  username: string | null
  email: string | null
  created_at: number
  last_used_at: number | null
  device: string | null
  suspended_at: number | null
  reports: number
}

export type Report = {
  id: string
  reason: string
  details: string
  evidence: number
  created_at: number
  resolved_at: number | null
  resolved_by: string | null
  outcome: "suspended" | "dismissed" | null
  note: string
  reported_id: string
  reported_name: string | null
  reported_username: string | null
  reported_suspended: boolean
  reported_gone: boolean
  reported_total: number
  reporter_id: string | null
  reporter_name: string | null
  reporter_username: string | null
}

export type ReportDetails = { report: Report; messages: { text: string; sent_at: number }[] }

export type LogEntry = {
  id: number
  admin: string
  action: string
  note: string
  created_at: number
  user_id: string | null
  user_name: string | null
  user_username: string | null
  report_id: string | null
}

export type AccountDetails = {
  account: Account
  online: boolean
  details: {
    terms: string | null
    terms_at: number | null
    notifications: boolean
    chats: number
    groups: number
    moments: number
    blocked_by: number
    reports_made: number
    files_size: number
    backup_size: number | null
    backup_at: number | null
    birth_date: string | null
    birth_checked_at: number | null
    has_guardian: boolean
    wards: number
  }
  reports: Report[]
  log: LogEntry[]
}

export type System = {
  storage: {
    files: number
    files_size: number
    moments: number
    moments_size: number
    backups: number
    backups_size: number
    waiting: number
    database: number
  }
  online: number
  uptime: number
  admins: string[]
  services: { notifications: boolean; calls: boolean; gifs: boolean; review: boolean }
}
