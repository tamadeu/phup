import { useSyncExternalStore } from "react"

type Theme = "light" | "dark"

const system = window.matchMedia("(prefers-color-scheme: dark)")
const listeners = new Set<() => void>()

function saved(): Theme | null {
  try {
    const value = localStorage.getItem("tema")
    return value === "light" || value === "dark" ? value : null
  } catch {
    return null
  }
}

let theme: Theme = saved() ?? (system.matches ? "dark" : "light")

function apply() {
  document.documentElement.classList.toggle("dark", theme === "dark")
  document.documentElement.style.colorScheme = theme
  listeners.forEach((listener) => listener())
}

system.addEventListener("change", () => {
  if (saved()) return
  theme = system.matches ? "dark" : "light"
  apply()
})
apply()

export function toggleTheme() {
  theme = theme === "dark" ? "light" : "dark"
  try {
    localStorage.setItem("tema", theme)
  } catch {
    // Sem onde guardar, vale até fechar a página.
  }
  apply()
}

export function useTheme() {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => theme
  )
}
