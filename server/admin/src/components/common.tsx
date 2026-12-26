import { keepPreviousData, useQuery } from "@tanstack/react-query"
import { ChevronLeftIcon, ChevronRightIcon, CircleAlertIcon } from "lucide-react"
import type { ReactNode } from "react"
import { useNavigate, useSearchParams } from "react-router"

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog"
import { Avatar, AvatarFallback } from "@/components/ui/avatar"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Empty, EmptyDescription, EmptyHeader, EmptyTitle } from "@/components/ui/empty"
import { Skeleton } from "@/components/ui/skeleton"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { get, type Page, type Report } from "@/lib/api"
import { formatNumber, reasonLabel } from "@/lib/format"

export function Problem({ error, onRetry }: { error: Error | null; onRetry: () => void }) {
  return (
    <Alert variant="destructive" className="max-w-lg">
      <CircleAlertIcon />
      <AlertTitle>Não foi possível carregar</AlertTitle>
      <AlertDescription>
        <p>{error?.message}</p>
        <Button size="sm" variant="outline" className="mt-2" onClick={() => onRetry()}>
          Tentar de novo
        </Button>
      </AlertDescription>
    </Alert>
  )
}

export function Loading({ rows = 6 }: { rows?: number }) {
  return (
    <div className="flex flex-col gap-3 p-4" role="status" aria-label="Carregando">
      {Array.from({ length: rows }, (_, i) => (
        <Skeleton key={i} className="h-10 w-full" />
      ))}
    </div>
  )
}

export function Nothing({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <Empty>
      <EmptyHeader>
        <EmptyTitle>{title}</EmptyTitle>
        {children && <EmptyDescription>{children}</EmptyDescription>}
      </EmptyHeader>
    </Empty>
  )
}

type Named = { name: string | null; username: string | null }

export function PersonName({ person, detail }: { person: Named; detail?: ReactNode }) {
  const name = person.name ?? "Sem nome"
  const initials = name
    .split(/\s+/)
    .slice(0, 2)
    .map((part) => part[0])
    .join("")
    .toUpperCase()
  return (
    <div className="flex min-w-0 items-center gap-3">
      <Avatar className="size-9">
        <AvatarFallback className="bg-secondary text-xs font-semibold text-secondary-foreground">{initials}</AvatarFallback>
      </Avatar>
      <div className="min-w-0">
        <p className="truncate font-medium">{name}</p>
        <p className="truncate text-sm text-muted-foreground">{detail ?? (person.username ? `@${person.username}` : "sem usuário")}</p>
      </div>
    </div>
  )
}

export function ReasonBadge({ reason }: { reason: string }) {
  return <Badge variant={reason === "child_safety" ? "destructive" : "secondary"}>{reasonLabel(reason)}</Badge>
}

export function OutcomeBadge({ report }: { report: Report }) {
  if (!report.resolved_at) return <Badge>Aberta</Badge>
  return <Badge variant="outline">{report.outcome === "suspended" ? "Conta suspensa" : "Arquivada"}</Badge>
}

/** Filtro e página ficam no endereço, para voltar ao mesmo lugar depois de abrir um item. */
export function useList<T>(name: string, path: string, initial = "") {
  const [params, setParams] = useSearchParams()
  const page = Math.max(0, Number(params.get("pagina") ?? 1) - 1 || 0)
  const status = params.get("filtro") ?? initial
  const q = params.get("busca") ?? ""
  const query = useQuery({
    queryKey: [name, page, status, q],
    queryFn: () => get<Page<T>>(`${path}?${new URLSearchParams({ page: String(page), status, q })}`),
    placeholderData: keepPreviousData,
  })
  const change = (values: Record<string, string>) =>
    setParams(
      (old) => {
        const next = new URLSearchParams(old)
        next.delete("pagina")
        for (const [key, value] of Object.entries(values)) value ? next.set(key, value) : next.delete(key)
        return next
      },
      { replace: true }
    )
  return { query, page, status, q, change }
}

export function Pages({ data, page, onChange }: { data: Page<unknown>; page: number; onChange: (page: number) => void }) {
  const pages = Math.max(1, Math.ceil(data.total / data.per_page))
  return (
    <div className="flex items-center justify-between gap-2 border-t px-4 py-3 text-sm text-muted-foreground">
      <span>
        {formatNumber(data.total)} {data.total === 1 ? "resultado" : "resultados"}
      </span>
      {pages > 1 && (
        <div className="flex items-center gap-2">
          <Button variant="outline" size="icon" disabled={page === 0} onClick={() => onChange(page - 1)} aria-label="Página anterior">
            <ChevronLeftIcon />
          </Button>
          <span className="tabular-nums">
            {page + 1} de {pages}
          </span>
          <Button variant="outline" size="icon" disabled={page + 1 >= pages} onClick={() => onChange(page + 1)} aria-label="Próxima página">
            <ChevronRightIcon />
          </Button>
        </div>
      )}
    </div>
  )
}

export function StatusTabs({ value, options, onChange }: { value: string; options: [string, string][]; onChange: (value: string) => void }) {
  return (
    <Tabs value={value} onValueChange={onChange} className="max-w-full overflow-x-auto">
      <TabsList>
        {options.map(([key, label]) => (
          <TabsTrigger key={key} value={key}>
            {label}
          </TabsTrigger>
        ))}
      </TabsList>
    </Tabs>
  )
}

/** Fecha o painel lateral mantendo o filtro e a página da lista. */
export function useClose(path: string) {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  return (open: boolean) => {
    if (!open) navigate({ pathname: path, search: params.toString() })
  }
}

export function Confirm(props: { trigger: ReactNode; title: string; description: string; action: string; danger?: boolean; onConfirm: () => void }) {
  return (
    <AlertDialog>
      <AlertDialogTrigger asChild>{props.trigger}</AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{props.title}</AlertDialogTitle>
          <AlertDialogDescription>{props.description}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>Cancelar</AlertDialogCancel>
          <AlertDialogAction variant={props.danger ? "destructive" : "default"} onClick={props.onConfirm}>
            {props.action}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}

export function Facts({ items }: { items: [string, ReactNode][] }) {
  return (
    <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 text-sm">
      {items.map(([label, value]) => (
        <div key={label} className="contents">
          <dt className="text-muted-foreground">{label}</dt>
          <dd className="min-w-0 text-right break-words">{value}</dd>
        </div>
      ))}
    </dl>
  )
}
