import "@/lib/theme"
import "./index.css"

import { QueryClientProvider } from "@tanstack/react-query"
import { StrictMode } from "react"
import { createRoot } from "react-dom/client"
import { BrowserRouter } from "react-router"

import { App } from "@/app"
import { Toaster } from "@/components/ui/sonner"
import { TooltipProvider } from "@/components/ui/tooltip"
import { queries } from "@/lib/api"

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <QueryClientProvider client={queries}>
      <BrowserRouter basename="/admin">
        <TooltipProvider>
          <App />
        </TooltipProvider>
      </BrowserRouter>
      <Toaster position="bottom-left" />
    </QueryClientProvider>
  </StrictMode>
)
