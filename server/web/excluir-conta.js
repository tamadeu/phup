"use strict";
const ask = document.getElementById("ask");
const confirmation = document.getElementById("confirm");
const email = document.getElementById("email");
const code = document.getElementById("code");
const status = document.getElementById("status");

async function send(form, path, body) {
  const button = form.querySelector("button");
  button.disabled = true;
  status.textContent = "Aguarde…";
  try {
    const response = await fetch(path, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    });
    if (response.ok) return true;
    status.textContent = (await response.json()).message;
  } catch {
    status.textContent = "Não deu certo. Confira a internet e tente de novo.";
  } finally {
    button.disabled = false;
  }
  return false;
}

ask.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!(await send(ask, "/v1/auth/code", { email: email.value }))) return;
  ask.hidden = true;
  confirmation.hidden = false;
  status.textContent = "Código enviado. Ele vale por 10 minutos.";
  code.focus();
});

confirmation.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!(await send(confirmation, "/v1/account/delete", { email: email.value, code: code.value }))) return;
  confirmation.hidden = true;
  status.textContent = "Conta excluída. Seus dados foram apagados dos nossos servidores.";
});
