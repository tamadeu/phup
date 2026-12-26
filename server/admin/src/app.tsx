import { useQuery, useQueryClient } from "@tanstack/react-query"
import { lazy, Suspense, useEffect } from "react"
import { Navigate, Route, Routes } from "react-router"

import { AppShell } from "@/components/app-shell"
import { Loading, Problem } from "@/components/common"
import { Spinner } from "@/components/ui/spinner"
import { ApiError, get } from "@/lib/api"
import { AccountsPage } from "@/pages/accounts"
import { LogPage } from "@/pages/log"
import { LoginPage } from "@/pages/login"
import { ReportsPage } from "@/pages/reports"
import { SystemPage } from "@/pages/system"

// Os gráficos são a parte mais pesada, e só esta tela os usa.
const OverviewPage = lazy(() => import("@/pages/overview").then((page) => ({ default: page.OverviewPage })))

export function App() {
  const client = useQueryClient()
  const me = useQuery({
    queryKey: ["me"],
    queryFn: () => get<{ email: string }>("/me"),
    staleTime: Infinity,
    // Conferir de novo ao voltar à página recomeçaria a tela de entrada, bem quando a pessoa foi buscar o código.
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  })

  // Se a sessão acabar no meio do uso, qualquer pedido recusado leva de volta à entrada.
  useEffect(
    () =>
      client.getQueryCache().subscribe(({ query, type }) => {
        const error = query.state.error
        if (type !== "updated" || query.queryKey[0] === "me") return
        if (error instanceof ApiError && error.status === 401) client.invalidateQueries({ queryKey: ["me"] })
      }),
    [client]
  )

  if (me.isPending) {
    return (
      <div className="grid min-h-svh place-items-center">
        <Spinner className="size-6" />
      </div>
    )
  }
  if (me.error instanceof ApiError && me.error.status === 401) return <LoginPage />
  if (!me.data) {
    return (
      <div className="grid min-h-svh place-items-center p-4">
        <Problem error={me.error} onRetry={me.refetch} />
      </div>
    )
  }
  return (
    <AppShell email={me.data.email}>
      <Routes>
        <Route
          index
          element={
            <Suspense fallback={<Loading />}>
              <OverviewPage />
            </Suspense>
          }
        />
        <Route path="denuncias/:id?" element={<ReportsPage />} />
        <Route path="contas/:id?" element={<AccountsPage />} />
        <Route path="registro" element={<LogPage />} />
        <Route path="sistema" element={<SystemPage />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </AppShell>
  )
}
