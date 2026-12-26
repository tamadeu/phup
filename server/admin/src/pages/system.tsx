import { useQuery } from "@tanstack/react-query"

import { Facts, Loading, Problem } from "@/components/common"
import { Badge } from "@/components/ui/badge"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { get, type System } from "@/lib/api"
import { formatDuration, formatNumber, formatSize } from "@/lib/format"

const services = [
  ["notifications", "Notificações", "Firebase, variável FCM_SERVICE_ACCOUNT"],
  ["calls", "Chamadas", "coturn, variáveis TURN_HOST e TURN_SECRET"],
  ["gifs", "Busca de GIFs", "Klipy, variável KLIPY_KEY"],
] as const

export function SystemPage() {
  const { data, error, refetch } = useQuery({ queryKey: ["system"], queryFn: () => get<System>("/system"), refetchInterval: 60_000 })
  if (error && !data) return <Problem error={error} onRetry={refetch} />
  if (!data) return <Loading />
  const { storage } = data
  const stored = (count: number, size: number) => (count === 0 ? "nenhum" : `${formatNumber(count)}, ${formatSize(size)}`)
  return (
    <div className="grid gap-4 lg:grid-cols-2">
      <Card>
        <CardHeader>
          <CardTitle>Serviços</CardTitle>
          <CardDescription>Mostra se cada um está configurado no servidor, não se está respondendo.</CardDescription>
        </CardHeader>
        <CardContent>
          <ul className="flex flex-col gap-4">
            {services.map(([key, label, detail]) => (
              <li key={key} className="flex items-center justify-between gap-4">
                <div className="min-w-0">
                  <p className="font-medium">{label}</p>
                  <p className="text-sm break-words text-muted-foreground">{detail}</p>
                </div>
                <Badge variant={data.services[key] ? "secondary" : "outline"}>{data.services[key] ? "Configurado" : "Desligado"}</Badge>
              </li>
            ))}
            <li className="flex items-center justify-between gap-4">
              <div className="min-w-0">
                <p className="font-medium">Conta de revisão da loja</p>
                <p className="text-sm break-words text-muted-foreground">Variável REVIEW_LOGIN. Deixe ativa só enquanto o Google analisa o app.</p>
              </div>
              <Badge variant={data.services.review ? "default" : "outline"}>{data.services.review ? "Ativa" : "Desligada"}</Badge>
            </li>
          </ul>
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <CardTitle>Armazenamento</CardTitle>
          <CardDescription>Backups, arquivos, momentos e mensagens chegam aqui já cifrados.</CardDescription>
        </CardHeader>
        <CardContent>
          <Facts
            items={[
              ["Banco de dados inteiro", formatSize(storage.database)],
              ["Backups", stored(storage.backups, storage.backups_size)],
              ["Arquivos esperando entrega", stored(storage.files, storage.files_size)],
              ["Momentos no ar", stored(storage.moments, storage.moments_size)],
              ["Mensagens esperando entrega", formatNumber(storage.waiting)],
            ]}
          />
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <CardTitle>Servidor</CardTitle>
        </CardHeader>
        <CardContent>
          <Facts
            items={[
              ["No ar há", formatDuration(data.uptime)],
              ["Contas conectadas agora", formatNumber(data.online)],
            ]}
          />
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <CardTitle>Quem administra</CardTitle>
          <CardDescription>Muda na variável ADMIN_EMAILS, no Dokploy.</CardDescription>
        </CardHeader>
        <CardContent>
          <ul className="flex flex-col gap-1">
            {data.admins.map((email) => (
              <li key={email} className="break-words">
                {email}
              </li>
            ))}
          </ul>
        </CardContent>
      </Card>
    </div>
  )
}
