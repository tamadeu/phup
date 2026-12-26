const number = new Intl.NumberFormat("pt-BR")
const dateTime = new Intl.DateTimeFormat("pt-BR", { dateStyle: "short", timeStyle: "short" })
const date = new Intl.DateTimeFormat("pt-BR", { dateStyle: "short" })
const relative = new Intl.RelativeTimeFormat("pt-BR", { numeric: "auto" })
const day = new Intl.DateTimeFormat("pt-BR", { day: "numeric", month: "short", timeZone: "UTC" })

export const formatNumber = (value: number) => number.format(value)
export const formatDateTime = (at: number) => dateTime.format(at)
export const formatDate = (at: number) => date.format(at)

/** `2026-12-25` vira `25 de dez.` */
export const formatDay = (value: string) => day.format(new Date(`${value}T00:00:00Z`))

/** `1980-05-01` vira `01/05/1980` */
export const formatBirth = (value: string) => value.split("-").reverse().join("/")

export function formatAgo(at: number) {
  const seconds = (at - Date.now()) / 1000
  if (seconds > -60) return "agora"
  if (seconds > -3600) return relative.format(Math.round(seconds / 60), "minute")
  if (seconds > -86_400) return relative.format(Math.round(seconds / 3600), "hour")
  if (seconds > -30 * 86_400) return relative.format(Math.round(seconds / 86_400), "day")
  return formatDate(at)
}

export function formatSize(bytes: number) {
  const units = ["B", "KB", "MB", "GB", "TB"]
  let unit = 0
  while (bytes >= 1024 && unit < units.length - 1) {
    bytes /= 1024
    unit++
  }
  return `${new Intl.NumberFormat("pt-BR", { maximumFractionDigits: bytes < 10 && unit > 0 ? 1 : 0 }).format(bytes)} ${units[unit]}`
}

export function formatDuration(seconds: number) {
  const days = Math.floor(seconds / 86_400)
  const hours = Math.floor((seconds % 86_400) / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  if (days > 0) return `${days} ${days === 1 ? "dia" : "dias"} e ${hours} h`
  return hours > 0 ? `${hours} h ${minutes} min` : `${minutes} min`
}

const reasons: Record<string, string> = {
  spam: "Spam ou golpe",
  harassment: "Assédio ou ofensa",
  violence: "Ameaça ou violência",
  sexual: "Conteúdo sexual indesejado",
  child_safety: "Risco a criança ou adolescente",
  impersonation: "Finge ser outra pessoa",
  other: "Outro motivo",
}
export const reasonLabel = (reason: string) => reasons[reason] ?? reason

const actions: Record<string, string> = {
  login: "Entrou no painel",
  suspend: "Suspendeu a conta",
  reactivate: "Reativou a conta",
  disconnect: "Desconectou o aparelho",
  birth_corrected: "Corrigiu a data de nascimento",
  birth_cleared: "Pediu um novo documento",
  report_suspended: "Suspendeu a conta por uma denúncia",
  report_dismissed: "Arquivou uma denúncia",
  report_reopened: "Reabriu uma denúncia",
}
export const actionLabel = (action: string) => actions[action] ?? action
