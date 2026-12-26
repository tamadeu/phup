import { useMutation, useQueryClient } from "@tanstack/react-query"
import { REGEXP_ONLY_DIGITS } from "input-otp"
import { useState } from "react"

import icon from "@/icone.svg"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { InputOTP, InputOTPGroup, InputOTPSlot } from "@/components/ui/input-otp"
import { Label } from "@/components/ui/label"
import { Spinner } from "@/components/ui/spinner"
import { post } from "@/lib/api"

export function LoginPage() {
  const client = useQueryClient()
  const [email, setEmail] = useState("")
  const [code, setCode] = useState("")
  const [sent, setSent] = useState(false)

  const ask = useMutation({
    mutationFn: () => post("/code", { email }),
    onSuccess: () => {
      setCode("")
      setSent(true)
    },
  })
  const enter = useMutation({
    mutationFn: (typed: string) => post("/login", { email, code: typed }),
    onSuccess: () => client.resetQueries(),
    onError: () => setCode(""),
  })
  const error = sent ? enter.error : ask.error

  return (
    <main className="grid min-h-svh place-items-center bg-sidebar p-4">
      <Card className="w-full max-w-sm">
        <CardHeader>
          <img src={icon} alt="" className="mb-2 size-12" />
          <CardTitle className="font-heading text-2xl">Phup Admin</CardTitle>
          <CardDescription>
            {sent ? `Se ${email} tiver acesso ao painel, um código de 6 números chega em instantes.` : "Entre com o e-mail de administração."}
          </CardDescription>
        </CardHeader>
        <CardContent>
          {sent ? (
            <div className="flex flex-col gap-4">
              <Label htmlFor="codigo">Código</Label>
              <InputOTP
                id="codigo"
                autoFocus
                maxLength={6}
                pattern={REGEXP_ONLY_DIGITS}
                value={code}
                onChange={setCode}
                onComplete={(typed: string) => enter.mutate(typed)}
                disabled={enter.isPending}
              >
                <InputOTPGroup>
                  {Array.from({ length: 6 }, (_, i) => (
                    <InputOTPSlot key={i} index={i} className="size-11 text-lg" />
                  ))}
                </InputOTPGroup>
              </InputOTP>
              {error && (
                <p role="alert" className="text-sm text-destructive">
                  {error.message}
                </p>
              )}
              <Button
                variant="ghost"
                onClick={() => {
                  enter.reset()
                  setSent(false)
                }}
              >
                Usar outro e-mail
              </Button>
            </div>
          ) : (
            <form
              className="flex flex-col gap-4"
              onSubmit={(event) => {
                event.preventDefault()
                ask.mutate()
              }}
            >
              <div className="flex flex-col gap-2">
                <Label htmlFor="email">E-mail</Label>
                <Input id="email" type="email" autoComplete="email" required autoFocus value={email} onChange={(event) => setEmail(event.target.value.trim())} />
              </div>
              {error && (
                <p role="alert" className="text-sm text-destructive">
                  {error.message}
                </p>
              )}
              <Button type="submit" size="lg" disabled={ask.isPending}>
                {ask.isPending && <Spinner />}
                Receber código
              </Button>
            </form>
          )}
        </CardContent>
      </Card>
    </main>
  )
}
