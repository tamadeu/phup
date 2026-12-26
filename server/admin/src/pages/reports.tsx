import { useQuery } from "@tanstack/react-query"
import { TriangleAlertIcon } from "lucide-react"
import { useState } from "react"
import { Link, useNavigate, useParams, useSearchParams } from "react-router"

import { Confirm, Loading, Nothing, OutcomeBadge, Pages, PersonName, Problem, ReasonBadge, StatusTabs, useClose, useList } from "@/components/common"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Card } from "@/components/ui/card"
import { Label } from "@/components/ui/label"
import { Sheet, SheetContent, SheetDescription, SheetFooter, SheetHeader, SheetTitle } from "@/components/ui/sheet"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { Textarea } from "@/components/ui/textarea"
import { get, post, useAction, type Report, type ReportDetails } from "@/lib/api"
import { formatAgo, formatDateTime, reasonLabel } from "@/lib/format"

export function ReportsPage() {
  const { id } = useParams()
  const { query, page, status, change } = useList<Report>("reports", "/reports", "open")
  const { data, error, refetch } = query
  const close = useClose("/denuncias")
  return (
    <>
      <StatusTabs
        value={status}
        options={[
          ["open", "Abertas"],
          ["resolved", "Resolvidas"],
          ["all", "Todas"],
        ]}
        onChange={(filtro) => change({ filtro })}
      />
      <Card className="gap-0 overflow-hidden py-0">
        {error && !data ? (
          <div className="p-4">
            <Problem error={error} onRetry={refetch} />
          </div>
        ) : !data ? (
          <Loading />
        ) : data.items.length === 0 ? (
          <Nothing title={status === "open" ? "Nenhuma denúncia aberta" : "Nenhuma denúncia aqui"}>As denúncias feitas no app aparecem aqui e chegam por e-mail.</Nothing>
        ) : (
          <>
            <ReportTable reports={data.items} />
            <Pages data={data} page={page} onChange={(next) => change({ pagina: String(next + 1) })} />
          </>
        )}
      </Card>
      <Sheet open={!!id} onOpenChange={close}>
        <SheetContent className="w-full gap-0 sm:max-w-lg">{id && <ReportView key={id} id={id} />}</SheetContent>
      </Sheet>
    </>
  )
}

export function ReportTable({ reports, compact }: { reports: Report[]; compact?: boolean }) {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const target = (report: Report) => ({ pathname: `/denuncias/${report.id}`, search: compact ? "" : params.toString() })
  return (
    <Table>
      <TableHeader>
        <TableRow>
          {!compact && <TableHead className="pl-4">Denunciado</TableHead>}
          <TableHead className={compact ? "pl-4" : "hidden sm:table-cell"}>Motivo</TableHead>
          <TableHead className="hidden md:table-cell">Situação</TableHead>
          <TableHead className="pr-4 text-right">Quando</TableHead>
        </TableRow>
      </TableHeader>
      <TableBody>
        {reports.map((report) => (
          <TableRow key={report.id} className="cursor-pointer" onClick={() => navigate(target(report))}>
            {!compact && (
              <TableCell className="max-w-56 py-3 pl-4">
                <Link to={target(report)} className="block" onClick={(event) => event.stopPropagation()}>
                  <PersonName person={{ name: report.reported_name, username: report.reported_username }} />
                </Link>
                <div className="mt-2 sm:hidden">
                  <ReasonBadge reason={report.reason} />
                </div>
              </TableCell>
            )}
            <TableCell className={compact ? "py-3 pl-4 whitespace-normal" : "hidden sm:table-cell"}>
              {compact ? (
                <Link to={target(report)} onClick={(event) => event.stopPropagation()}>
                  <ReasonBadge reason={report.reason} />
                </Link>
              ) : (
                <ReasonBadge reason={report.reason} />
              )}
            </TableCell>
            <TableCell className="hidden md:table-cell">
              <OutcomeBadge report={report} />
            </TableCell>
            <TableCell className="pr-4 text-right text-muted-foreground" title={formatDateTime(report.created_at)}>
              {formatAgo(report.created_at)}
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

function ReportView({ id }: { id: string }) {
  const { data, error, refetch } = useQuery({ queryKey: ["report", id], queryFn: () => get<ReportDetails>(`/reports/${id}`) })
  const report = data?.report
  return (
    <>
      <SheetHeader className="border-b pr-12">
        <SheetTitle className="font-heading text-xl">{report ? reasonLabel(report.reason) : "Denúncia"}</SheetTitle>
        <SheetDescription>{report ? `Recebida em ${formatDateTime(report.created_at)}` : "Carregando"}</SheetDescription>
      </SheetHeader>
      {error && !data ? (
        <div className="p-4">
          <Problem error={error} onRetry={refetch} />
        </div>
      ) : !data || !report ? (
        <Loading rows={4} />
      ) : (
        <>
          <div className="flex flex-1 flex-col gap-6 overflow-y-auto p-4">
            {report.reason === "child_safety" && (
              <Alert variant="destructive">
                <TriangleAlertIcon />
                <AlertTitle>Não apague nada</AlertTitle>
                <AlertDescription>Guarde esta denúncia e comunique as autoridades hoje mesmo.</AlertDescription>
              </Alert>
            )}
            <section className="flex flex-col gap-2">
              <h2 className="text-sm font-semibold text-muted-foreground">Denunciado</h2>
              <Person id={report.reported_id} gone={report.reported_gone} person={{ name: report.reported_name, username: report.reported_username }}>
                {report.reported_suspended && <Badge variant="outline">Suspensa</Badge>}
                {report.reported_total > 1 && <Badge variant="secondary">{report.reported_total} denúncias</Badge>}
              </Person>
            </section>
            <section className="flex flex-col gap-2">
              <h2 className="text-sm font-semibold text-muted-foreground">Quem denunciou</h2>
              <Person id={report.reporter_id} gone={!report.reporter_id} person={{ name: report.reporter_name, username: report.reporter_username }} />
            </section>
            {report.details && (
              <section className="flex flex-col gap-2">
                <h2 className="text-sm font-semibold text-muted-foreground">O que a pessoa contou</h2>
                <p className="whitespace-pre-wrap break-words">{report.details}</p>
              </section>
            )}
            <section className="flex flex-col gap-2">
              <h2 className="text-sm font-semibold text-muted-foreground">Mensagens mostradas</h2>
              {data.messages.length === 0 ? (
                <p className="text-sm">Quem denunciou não mostrou mensagens.</p>
              ) : (
                <>
                  <p className="text-sm text-muted-foreground">Texto enviado por quem denunciou. As conversas são cifradas, e o servidor não tem como confirmar o conteúdo.</p>
                  {data.messages.map((message, i) => (
                    <div key={i} className="rounded-xl bg-muted px-3 py-2">
                      <p className="whitespace-pre-wrap break-words">{message.text}</p>
                      <p className="mt-1 text-xs text-muted-foreground">{formatDateTime(message.sent_at)}</p>
                    </div>
                  ))}
                </>
              )}
            </section>
          </div>
          <Decision report={report} />
        </>
      )}
    </>
  )
}

function Person({ id, gone, person, children }: { id: string | null; gone: boolean; person: { name: string | null; username: string | null }; children?: React.ReactNode }) {
  if (gone || !id) return <p className="text-sm">Conta excluída</p>
  return (
    <div className="flex flex-wrap items-center gap-2 rounded-xl border p-3">
      <div className="min-w-0 flex-1">
        <PersonName person={person} />
      </div>
      {children}
      <Button asChild variant="outline" size="sm">
        <Link to={`/contas/${id}`}>Ver conta</Link>
      </Button>
    </div>
  )
}

function Decision({ report }: { report: Report }) {
  const [note, setNote] = useState("")
  const resolve = useAction((outcome: "suspended" | "dismissed") => post(`/reports/${report.id}/resolve`, { outcome, note }), "Denúncia resolvida")
  const reopen = useAction(() => post(`/reports/${report.id}/reopen`), "Denúncia reaberta")
  const who = report.reported_username ? `@${report.reported_username}` : "essa conta"
  if (report.resolved_at) {
    return (
      <SheetFooter className="border-t">
        <div className="flex flex-col gap-1 text-sm">
          <div>
            <OutcomeBadge report={report} />
          </div>
          <p className="text-muted-foreground">
            Por {report.resolved_by}, em {formatDateTime(report.resolved_at)}
          </p>
          {report.note && <p className="whitespace-pre-wrap break-words">{report.note}</p>}
        </div>
        <Button variant="outline" disabled={reopen.isPending} onClick={() => reopen.mutate()}>
          Reabrir
        </Button>
      </SheetFooter>
    )
  }
  return (
    <SheetFooter className="border-t">
      <Label htmlFor="nota">Anotação interna</Label>
      <Textarea id="nota" rows={2} maxLength={1000} value={note} onChange={(event) => setNote(event.target.value)} placeholder="Opcional. Só quem administra vê." />
      <div className="grid grid-cols-2 gap-2">
        <Confirm
          trigger={
            <Button variant="outline" disabled={resolve.isPending}>
              Arquivar
            </Button>
          }
          title="Arquivar a denúncia?"
          description="Ela sai da fila sem punição. Dá para reabrir depois."
          action="Arquivar"
          onConfirm={() => resolve.mutate("dismissed")}
        />
        {/* Uma conta excluída não tem o que suspender. */}
        <Confirm
          trigger={
            <Button variant="destructive" disabled={resolve.isPending || report.reported_gone}>
              Suspender conta
            </Button>
          }
          title={`Suspender ${who}?`}
          description="A pessoa é desconectada na hora e não entra mais, nem criando outra conta com o mesmo e-mail. Os momentos dela somem. Dá para reativar depois."
          action="Suspender"
          danger
          onConfirm={() => resolve.mutate("suspended")}
        />
      </div>
    </SheetFooter>
  )
}
