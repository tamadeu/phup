import { useQuery } from "@tanstack/react-query"
import { SearchIcon } from "lucide-react"
import { useEffect, useState } from "react"
import { Link, useNavigate, useParams, useSearchParams } from "react-router"

import { Confirm, Facts, Loading, Nothing, Pages, PersonName, Problem, StatusTabs, useClose, useList } from "@/components/common"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Card } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { Separator } from "@/components/ui/separator"
import { Sheet, SheetContent, SheetDescription, SheetFooter, SheetHeader, SheetTitle } from "@/components/ui/sheet"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { Textarea } from "@/components/ui/textarea"
import { get, post, useAction, type Account, type AccountDetails } from "@/lib/api"
import { actionLabel, formatAgo, formatBirth, formatDate, formatDateTime, formatNumber, formatSize } from "@/lib/format"
import { ReportTable } from "@/pages/reports"

export function AccountsPage() {
  const { id } = useParams()
  const { query, page, status, q, change } = useList<Account>("accounts", "/accounts")
  const { data, error, refetch } = query
  const close = useClose("/contas")
  const [text, setText] = useState(q)
  useEffect(() => {
    if (text === q) return
    const timer = setTimeout(() => change({ busca: text }), 300)
    return () => clearTimeout(timer)
    // Só o que a pessoa digita dispara a busca.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [text])
  return (
    <>
      <div className="flex flex-col gap-3 md:flex-row md:items-center md:justify-between">
        <div className="relative md:w-80">
          <SearchIcon className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
          <Input type="search" className="bg-card pl-9" placeholder="Nome, usuário ou e-mail" aria-label="Buscar contas" value={text} onChange={(event) => setText(event.target.value)} />
        </div>
        <StatusTabs
          value={status || "all"}
          options={[
            ["all", "Todas"],
            ["reported", "Denunciadas"],
            ["suspended", "Suspensas"],
            ["incomplete", "Sem perfil"],
          ]}
          onChange={(filtro) => change({ filtro })}
        />
      </div>
      <Card className="gap-0 overflow-hidden py-0">
        {error && !data ? (
          <div className="p-4">
            <Problem error={error} onRetry={refetch} />
          </div>
        ) : !data ? (
          <Loading />
        ) : data.items.length === 0 ? (
          <Nothing title="Nenhuma conta encontrada">Confira a busca e o filtro.</Nothing>
        ) : (
          <>
            <AccountTable accounts={data.items} />
            <Pages data={data} page={page} onChange={(next) => change({ pagina: String(next + 1) })} />
          </>
        )}
      </Card>
      <Sheet open={!!id} onOpenChange={close}>
        <SheetContent className="w-full gap-0 sm:max-w-lg">{id && <AccountView key={id} id={id} />}</SheetContent>
      </Sheet>
    </>
  )
}

function AccountTable({ accounts }: { accounts: Account[] }) {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const target = (account: Account) => ({ pathname: `/contas/${account.id}`, search: params.toString() })
  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead className="pl-4">Pessoa</TableHead>
          <TableHead className="hidden lg:table-cell">E-mail</TableHead>
          <TableHead className="hidden md:table-cell">Aparelho</TableHead>
          <TableHead className="hidden lg:table-cell">Criada</TableHead>
          <TableHead className="pr-4 text-right">Último uso</TableHead>
        </TableRow>
      </TableHeader>
      <TableBody>
        {accounts.map((account) => (
          <TableRow key={account.id} className="cursor-pointer" onClick={() => navigate(target(account))}>
            <TableCell className="max-w-60 py-3 pl-4">
              <Link to={target(account)} className="block" onClick={(event) => event.stopPropagation()}>
                <PersonName person={account} />
              </Link>
              {(account.suspended_at || account.reports > 0) && (
                <div className="mt-2 flex flex-wrap gap-1">
                  {account.suspended_at && <Badge variant="outline">Suspensa</Badge>}
                  {account.reports > 0 && <Badge variant="secondary">{account.reports === 1 ? "1 denúncia" : `${account.reports} denúncias`}</Badge>}
                </div>
              )}
            </TableCell>
            <TableCell className="hidden max-w-60 truncate lg:table-cell">{account.email}</TableCell>
            <TableCell className="hidden max-w-44 truncate md:table-cell">{account.device || "nenhum"}</TableCell>
            <TableCell className="hidden lg:table-cell">{formatDate(account.created_at)}</TableCell>
            <TableCell className="pr-4 text-right text-muted-foreground">{account.last_used_at ? formatAgo(account.last_used_at) : "desconectada"}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

function AccountView({ id }: { id: string }) {
  const { data, error, refetch } = useQuery({ queryKey: ["account", id], queryFn: () => get<AccountDetails>(`/accounts/${id}`) })
  if (!data) {
    return (
      <>
        <SheetHeader className="border-b pr-12">
          <SheetTitle className="font-heading text-xl">Conta</SheetTitle>
          <SheetDescription>{error ? "Não foi possível abrir" : "Carregando"}</SheetDescription>
        </SheetHeader>
        {error ? (
          <div className="p-4">
            <Problem error={error} onRetry={refetch} />
          </div>
        ) : (
          <Loading rows={4} />
        )}
      </>
    )
  }
  const { account, details, online, reports, log } = data
  return (
    <>
      <SheetHeader className="border-b pr-12">
        <SheetTitle className="font-heading text-xl">{account.name ?? "Sem nome"}</SheetTitle>
        <SheetDescription>{account.username ? `@${account.username}` : "Ainda não escolheu o usuário"}</SheetDescription>
        <div className="flex flex-wrap gap-1 pt-1">
          {account.suspended_at && <Badge variant="destructive">Suspensa em {formatDate(account.suspended_at)}</Badge>}
          {online && <Badge>Conectada agora</Badge>}
          {!account.email && <Badge variant="outline">Conta excluída</Badge>}
        </div>
      </SheetHeader>
      <div className="flex flex-1 flex-col gap-5 overflow-y-auto p-4">
        <Facts
          items={[
            ["E-mail", account.email ?? "apagado"],
            ["Criada", formatDateTime(account.created_at)],
            ["Último uso", account.last_used_at ? formatDateTime(account.last_used_at) : "desconectada"],
            ["Aparelho", account.device || "nenhum"],
            ["Notificações", details.notifications ? "ligadas" : "desligadas"],
            ["Termos aceitos", details.terms_at ? formatDateTime(details.terms_at) : "sem registro"],
          ]}
        />
        <Separator />
        <Facts
          items={[
            ["Conversas a dois", formatNumber(details.chats)],
            ["Grupos", formatNumber(details.groups)],
            ["Momentos no ar", formatNumber(details.moments)],
            ["Arquivos esperando entrega", formatSize(details.files_size)],
            ["Backup", details.backup_at ? `${formatSize(details.backup_size ?? 0)}, em ${formatDate(details.backup_at)}` : "não usa"],
            ["Bloqueada por", details.blocked_by === 1 ? "1 pessoa" : `${formatNumber(details.blocked_by)} pessoas`],
            ["Denúncias que fez", formatNumber(details.reports_made)],
          ]}
        />
        <p className="text-sm text-muted-foreground">O conteúdo das conversas é cifrado e não aparece aqui, nem com quem a pessoa fala.</p>
        <Age account={account} details={details} />
        {reports.length > 0 && (
          <section className="flex flex-col gap-2">
            <h2 className="font-semibold">Denúncias recebidas</h2>
            <div className="overflow-hidden rounded-xl border">
              <ReportTable reports={reports} compact />
            </div>
          </section>
        )}
        {log.length > 0 && (
          <section className="flex flex-col gap-2">
            <h2 className="font-semibold">Ações da administração</h2>
            <ul className="flex flex-col gap-3 text-sm">
              {log.map((entry) => (
                <li key={entry.id}>
                  <p>{actionLabel(entry.action)}</p>
                  {entry.note && <p className="whitespace-pre-wrap break-words">{entry.note}</p>}
                  <p className="text-muted-foreground">
                    {entry.admin}, {formatDateTime(entry.created_at)}
                  </p>
                </li>
              ))}
            </ul>
          </section>
        )}
      </div>
      {account.email && <Actions account={account} />}
    </>
  )
}

/** A revisão por uma pessoa, prometida na política de privacidade para quando a leitura do documento erra. */
function Age({ account, details }: { account: Account; details: AccountDetails["details"] }) {
  const [open, setOpen] = useState(false)
  const [birth, setBirth] = useState("")
  const [note, setNote] = useState("")
  const save = useAction((value: string | null) => post(`/accounts/${account.id}/birth`, { birth: value, note }).then(close), "Idade atualizada")
  function close() {
    setOpen(false)
    setBirth("")
    setNote("")
  }
  return (
    <section className="flex flex-col gap-3">
      <h2 className="font-semibold">Idade</h2>
      <Facts
        items={[
          ["Data de nascimento", details.birth_date ? formatBirth(details.birth_date) : "não confirmada"],
          ...(details.birth_checked_at ? [["Conferida", formatDateTime(details.birth_checked_at)] as [string, string]] : []),
          ["Tem guardião", details.has_guardian ? "sim" : "não"],
          ["É guardiã de", details.wards === 1 ? "1 pessoa" : `${formatNumber(details.wards)} pessoas`],
        ]}
      />
      {account.email && !open && (
        <Button variant="outline" onClick={() => setOpen(true)}>
          Corrigir idade
        </Button>
      )}
      {open && (
        <div className="flex flex-col gap-3 rounded-xl border p-4">
          <p className="text-sm text-muted-foreground">Use quando a pessoa reclamar que a leitura do documento errou. Não guarde nem anote dados do documento.</p>
          <Label htmlFor="nascimento">Data de nascimento certa</Label>
          <Input id="nascimento" type="date" value={birth} onChange={(event) => setBirth(event.target.value)} />
          <Label htmlFor="motivo">Como você conferiu</Label>
          <Textarea id="motivo" rows={2} maxLength={1000} value={note} onChange={(event) => setNote(event.target.value)} placeholder="Obrigatório. Fica no registro." />
          <div className="grid grid-cols-2 gap-2">
            <Button variant="outline" onClick={close}>
              Cancelar
            </Button>
            <Button disabled={!birth || !note.trim() || save.isPending} onClick={() => save.mutate(birth)}>
              Salvar data
            </Button>
          </div>
          <Confirm
            trigger={
              <Button variant="outline" disabled={!note.trim() || save.isPending}>
                Pedir novo documento
              </Button>
            }
            title="Pedir um novo documento?"
            description="A data atual é apagada e a pessoa ganha novas tentativas de envio. Se ela for guardiã de alguém, os vínculos são desfeitos."
            action="Pedir"
            onConfirm={() => save.mutate(null)}
          />
        </div>
      )}
    </section>
  )
}

function Actions({ account }: { account: Account }) {
  const disconnect = useAction(() => post(`/accounts/${account.id}/disconnect`), "Aparelho desconectado")
  const suspend = useAction(() => post(`/accounts/${account.id}/suspend`), "Conta suspensa")
  const reactivate = useAction(() => post(`/accounts/${account.id}/reactivate`), "Conta reativada")
  const who = account.username ? `@${account.username}` : account.email
  if (account.suspended_at) {
    return (
      <SheetFooter className="border-t">
        <Confirm
          trigger={<Button disabled={reactivate.isPending}>Reativar conta</Button>}
          title={`Reativar ${who}?`}
          description="A pessoa volta a poder entrar com o mesmo e-mail."
          action="Reativar"
          onConfirm={() => reactivate.mutate()}
        />
      </SheetFooter>
    )
  }
  return (
    <SheetFooter className="grid grid-cols-2 gap-2 border-t">
      <Confirm
        trigger={
          <Button variant="outline" disabled={!account.last_used_at || disconnect.isPending}>
            Desconectar
          </Button>
        }
        title={`Desconectar ${who}?`}
        description="O aparelho sai da conta e perde o histórico guardado nele, se a pessoa não tiver backup. Use quando ela perder o celular e pedir."
        action="Desconectar"
        danger
        onConfirm={() => disconnect.mutate()}
      />
      <Confirm
        trigger={
          <Button variant="destructive" disabled={suspend.isPending}>
            Suspender
          </Button>
        }
        title={`Suspender ${who}?`}
        description="A pessoa é desconectada na hora e não entra mais, nem criando outra conta com o mesmo e-mail. Os momentos dela somem. Dá para reativar depois."
        action="Suspender"
        danger
        onConfirm={() => suspend.mutate()}
      />
    </SheetFooter>
  )
}
