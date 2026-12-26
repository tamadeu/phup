import { TriangleAlertIcon } from "lucide-react"
import type { ReactNode } from "react"
import { Link } from "react-router"
import { Bar, BarChart, CartesianGrid, XAxis, YAxis } from "recharts"

import { useOverview } from "@/components/app-shell"
import { Loading, Problem } from "@/components/common"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card"
import { ChartContainer, ChartTooltip, ChartTooltipContent } from "@/components/ui/chart"
import type { Overview } from "@/lib/api"
import { formatDay, formatNumber, formatSize, reasonLabel } from "@/lib/format"

export function OverviewPage() {
  const { data, error, refetch } = useOverview()
  if (error && !data) return <Problem error={error} onRetry={refetch} />
  if (!data) return <Loading />
  const { totals } = data
  const measured = data.days.filter((day) => day.active !== null).length
  return (
    <>
      {totals.reports_child_safety > 0 && (
        <Alert variant="destructive">
          <TriangleAlertIcon />
          <AlertTitle className="line-clamp-none">
            {totals.reports_child_safety === 1 ? "Uma denúncia aberta de risco" : `${totals.reports_child_safety} denúncias abertas de risco`} a criança ou adolescente
          </AlertTitle>
          <AlertDescription>
            <p>Leia hoje. Não apague nada e comunique as autoridades.</p>
            <Button asChild size="sm" variant="outline" className="mt-2">
              <Link to="/denuncias">Ver denúncias</Link>
            </Button>
          </AlertDescription>
        </Alert>
      )}
      <div className="grid grid-cols-2 gap-3 md:gap-4 lg:grid-cols-4">
        <Stat label="Contas" value={totals.accounts}>
          {formatNumber(totals.new_week)} {totals.new_week === 1 ? "nova" : "novas"} em 7 dias, {formatNumber(totals.new_previous_week)} nos 7 anteriores
        </Stat>
        <Stat label="Ativas em 24 horas" value={totals.active_day}>
          {formatNumber(totals.active_week)} em 7 dias, {formatNumber(totals.active_month)} em 30
        </Stat>
        <Stat label="Conectadas agora" value={data.online}>
          com o app aberto ou em chamada
        </Stat>
        <Stat label="Denúncias abertas" value={totals.reports_open}>
          <Link to="/denuncias" className="text-primary underline-offset-4 hover:underline">
            Ver denúncias
          </Link>
        </Stat>
      </div>
      <div className="grid gap-4 lg:grid-cols-2">
        <Daily title="Contas novas por dia" days={data.days} field="signups" color="var(--chart-1)" label="Novas" />
        <Daily
          title="Contas ativas por dia"
          days={data.days}
          field="active"
          color="var(--chart-2)"
          label="Ativas"
          note={measured < 30 ? `Contagem iniciada há ${measured === 1 ? "um dia" : `${measured} dias`}. Antes disso não há dados.` : undefined}
        />
      </div>
      <div className="grid gap-4 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>Motivos das denúncias</CardTitle>
            <CardDescription>Últimos 30 dias, abertas e resolvidas</CardDescription>
          </CardHeader>
          <CardContent>
            {data.reasons.length === 0 ? <p className="text-sm text-muted-foreground">Nenhuma denúncia no período.</p> : <Reasons reasons={data.reasons} />}
          </CardContent>
        </Card>
        <Card>
          <CardHeader>
            <CardTitle>Serviço</CardTitle>
            <CardDescription>Totais de agora</CardDescription>
          </CardHeader>
          <CardContent className="grid grid-cols-3 gap-4">
            {(
              [
                ["Grupos", formatNumber(totals.groups)],
                ["Suspensas", formatNumber(totals.suspended)],
                ["Banco", formatSize(totals.storage)],
              ] as const
            ).map(([label, value]) => (
              <div key={label}>
                <p className="text-sm text-muted-foreground">{label}</p>
                <p className="font-heading text-2xl font-semibold">{value}</p>
              </div>
            ))}
          </CardContent>
        </Card>
      </div>
    </>
  )
}

function Stat({ label, value, children }: { label: string; value: number; children: ReactNode }) {
  return (
    <Card className="gap-1 px-4 py-4">
      <p className="text-sm text-muted-foreground">{label}</p>
      <p className="font-heading text-3xl font-semibold">{formatNumber(value)}</p>
      <p className="text-sm text-muted-foreground">{children}</p>
    </Card>
  )
}

function Daily(props: { title: string; days: Overview["days"]; field: "signups" | "active"; color: string; label: string; note?: string }) {
  const total = props.days.reduce((sum, day) => Math.max(sum, day[props.field] ?? 0), 0)
  return (
    <Card>
      <CardHeader>
        <CardTitle>{props.title}</CardTitle>
        <CardDescription>Últimos 30 dias, no horário de Brasília</CardDescription>
      </CardHeader>
      <CardContent>
        <ChartContainer
          config={{ [props.field]: { label: props.label, color: props.color } }}
          className="aspect-auto h-52 w-full"
          role="img"
          aria-label={`${props.title}. Maior valor: ${total}. Hoje: ${props.days.at(-1)?.[props.field] ?? 0}.`}
        >
          <BarChart data={props.days} margin={{ left: 0, right: 0, top: 8 }}>
            <CartesianGrid vertical={false} />
            <XAxis dataKey="day" tickLine={false} axisLine={false} tickMargin={8} minTickGap={40} tickFormatter={formatDay} />
            <YAxis width={32} tickLine={false} axisLine={false} allowDecimals={false} tickCount={5} domain={[0, (max: number) => Math.max(4, Math.ceil(max / 4) * 4)]} />
            <ChartTooltip content={<ChartTooltipContent labelFormatter={(value) => formatDay(String(value))} />} />
            <Bar dataKey={props.field} fill={`var(--color-${props.field})`} radius={[4, 4, 0, 0]} maxBarSize={24} />
          </BarChart>
        </ChartContainer>
      </CardContent>
      {props.note && <CardFooter className="text-sm text-muted-foreground">{props.note}</CardFooter>}
    </Card>
  )
}

function Reasons({ reasons }: { reasons: Overview["reasons"] }) {
  const most = Math.max(...reasons.map((reason) => reason.total))
  return (
    <ul className="flex flex-col gap-3">
      {reasons.map(({ reason, total }) => (
        <li key={reason} className="text-sm">
          <div className="mb-1 flex justify-between gap-4">
            <span>{reasonLabel(reason)}</span>
            <span className="font-medium tabular-nums">{formatNumber(total)}</span>
          </div>
          <div className="h-2 rounded-full bg-muted">
            <div className={`h-full rounded-full ${reason === "child_safety" ? "bg-destructive" : "bg-chart-1"}`} style={{ width: `${(total / most) * 100}%` }} />
          </div>
        </li>
      ))}
    </ul>
  )
}
