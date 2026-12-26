import { fileURLToPath } from "node:url"

import tailwindcss from "@tailwindcss/vite"
import react from "@vitejs/plugin-react"
import { defineConfig } from "vite"

export default defineConfig({
  base: "/admin/",
  plugins: [react(), tailwindcss()],
  resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
  // Nada embutido na página: a política de segurança do servidor só aceita arquivos próprios.
  build: { assetsInlineLimit: 0 },
  // Em desenvolvimento, o servidor em Rust roda à parte.
  server: { proxy: { "/v1": "http://localhost:8080" } },
})
