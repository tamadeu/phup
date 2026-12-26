import { Link } from "react-router"

import { Loading, Nothing, Pages, Problem, useList } from "@/components/common"
import { Card } from "@/components/ui/card"
import type { LogEntry } from "@/lib/api"
import { actionLabel, formatDateTime } from "@/lib/format"

export function LogPage() {
  const { query, page, change } = useList<LogEntry>("log", "/log")
  const { data, error, refetch } = query
  return (
    <>
      <p className="text-sm text-muted-foreground">O que cada administrador fez no último ano.</p>
      <Card className="gap-0 overflow-hidden py-0">
        {error && !data ? (
          <div className="p-4">
            <Problem error={error} onRetry={refetch} />
          </div>
        ) : !data ? (
          <Loading />
        ) : data.items.length === 0 ? (
          <Nothing title="Nada registrado ainda" />
        ) : (
          <>
            <ul className="divide-y">
              {data.items.map((entry) => (
                <li key={entry.id} className="flex flex-col gap-1 px-4 py-3 sm:flex-row sm:items-start sm:justify-between sm:gap-6">
                  <div className="min-w-0">
                    <p>
                      {actionLabel(entry.action)}
                      {entry.user_id && (
                        <>
                          {": "}
                          <Link to={`/contas/${entry.user_id}`} className="font-medium text-primary underline-offset-4 hover:underline">
                            {entry.user_username ? `@${entry.user_username}` : (entry.user_name ?? "sem nome")}
                          </Link>
                        </>
                      )}
                    </p>
                    {entry.note && <p className="text-sm break-words whitespace-pre-wrap">{entry.note}</p>}
                    {entry.report_id && (
                      <Link to={`/denuncias/${entry.report_id}`} className="text-sm text-primary underline-offset-4 hover:underline">
                        Ver denúncia
                      </Link>
                    )}
                  </div>
                  <p className="shrink-0 text-sm text-muted-foreground sm:text-right">
                    {entry.admin}
                    <br />
                    {formatDateTime(entry.created_at)}
                  </p>
                </li>
              ))}
            </ul>
            <Pages data={data} page={page} onChange={(next) => change({ pagina: String(next + 1) })} />
          </>
        )}
      </Card>
    </>
  )
}
