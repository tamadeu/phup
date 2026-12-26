import { useQuery, useQueryClient } from "@tanstack/react-query"
import { FlagIcon, HistoryIcon, LayoutDashboardIcon, LogOutIcon, MoonIcon, ServerIcon, SunIcon, UsersIcon } from "lucide-react"
import { useEffect, type ReactNode } from "react"
import { Link, useLocation } from "react-router"
import { toast } from "sonner"

import icon from "@/icone.svg"
import { Button } from "@/components/ui/button"
import {
  Sidebar,
  SidebarContent,
  SidebarFooter,
  SidebarGroup,
  SidebarGroupContent,
  SidebarHeader,
  SidebarInset,
  SidebarMenu,
  SidebarMenuBadge,
  SidebarMenuButton,
  SidebarMenuItem,
  SidebarProvider,
  SidebarTrigger,
  useSidebar,
} from "@/components/ui/sidebar"
import { get, post, type Overview } from "@/lib/api"
import { toggleTheme, useTheme } from "@/lib/theme"

const links = [
  { path: "/", label: "Visão geral", icon: LayoutDashboardIcon },
  { path: "/denuncias", label: "Denúncias", icon: FlagIcon },
  { path: "/contas", label: "Contas", icon: UsersIcon },
  { path: "/registro", label: "Registro", icon: HistoryIcon },
  { path: "/sistema", label: "Sistema", icon: ServerIcon },
]

export const useOverview = () =>
  useQuery({ queryKey: ["overview"], queryFn: () => get<Overview>("/overview"), refetchInterval: 60_000 })

export function AppShell({ email, children }: { email: string; children: ReactNode }) {
  const { pathname } = useLocation()
  const current = links.find((link) => (link.path === "/" ? pathname === "/" : pathname.startsWith(link.path)))
  const label = current?.label ?? "Phup"
  useEffect(() => {
    document.title = `${label} · Phup Admin`
  }, [label])
  return (
    <SidebarProvider>
      <Navigation email={email} active={current?.path} />
      <SidebarInset className="min-w-0">
        <header className="flex h-14 items-center gap-2 px-4 md:px-6">
          <SidebarTrigger className="-ml-1.5" aria-label="Abrir ou fechar o menu" />
          <h1 className="text-xl font-semibold">{label}</h1>
          <ThemeButton />
        </header>
        <main className="flex w-full max-w-6xl flex-1 flex-col gap-4 px-4 pb-10 md:px-6">{children}</main>
      </SidebarInset>
    </SidebarProvider>
  )
}

function ThemeButton() {
  const dark = useTheme() === "dark"
  return (
    <Button variant="ghost" size="icon" className="ml-auto" onClick={toggleTheme} aria-label={dark ? "Usar o tema claro" : "Usar o tema escuro"}>
      {dark ? <SunIcon /> : <MoonIcon />}
    </Button>
  )
}

function Navigation({ email, active }: { email: string; active?: string }) {
  const { setOpenMobile } = useSidebar()
  const open = useOverview().data?.totals.reports_open ?? 0
  const client = useQueryClient()
  const leave = async () => {
    try {
      await post("/logout")
      client.clear()
      window.location.assign("/admin")
    } catch (error) {
      toast.error((error as Error).message)
    }
  }
  return (
    <Sidebar>
      <SidebarHeader>
        <div className="flex items-center gap-2.5 px-2 py-1.5">
          <img src={icon} alt="" className="size-8" />
          <span className="font-heading text-lg font-semibold">Phup Admin</span>
        </div>
      </SidebarHeader>
      <SidebarContent>
        <SidebarGroup>
          <SidebarGroupContent>
            <SidebarMenu>
              {links.map((link) => (
                <SidebarMenuItem key={link.path}>
                  <SidebarMenuButton asChild isActive={active === link.path} className="h-10">
                    <Link to={link.path} onClick={() => setOpenMobile(false)} aria-current={active === link.path ? "page" : undefined}>
                      <link.icon />
                      <span>{link.label}</span>
                    </Link>
                  </SidebarMenuButton>
                  {link.path === "/denuncias" && open > 0 && (
                    <SidebarMenuBadge className="top-2.5" aria-label={`${open} abertas`}>
                      {open}
                    </SidebarMenuBadge>
                  )}
                </SidebarMenuItem>
              ))}
            </SidebarMenu>
          </SidebarGroupContent>
        </SidebarGroup>
      </SidebarContent>
      <SidebarFooter>
        <p className="truncate px-2 text-sm text-sidebar-foreground/80" title={email}>
          {email}
        </p>
        <SidebarMenu>
          <SidebarMenuItem>
            <SidebarMenuButton onClick={leave} className="h-10">
              <LogOutIcon />
              <span>Sair</span>
            </SidebarMenuButton>
          </SidebarMenuItem>
        </SidebarMenu>
      </SidebarFooter>
    </Sidebar>
  )
}
