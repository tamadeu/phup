# Phup

App de conversas da Kobbo.

- `android/`: app em Kotlin com Jetpack Compose
- `server/`: servidor em Rust, com Axum e PostgreSQL

## Servidor

O login é por código de 6 números enviado por e-mail, sem senha. As mensagens entram por HTTP e saem por WebSocket.

Para rodar no computador:

```sh
cd server
docker run -d --name phup-db -e POSTGRES_PASSWORD=dev -p 5432:5432 postgres:17-alpine
export DATABASE_URL=postgres://postgres:dev@localhost:5432/postgres
export PHUP_SECRET=$(openssl rand -hex 32)
export PHUP_DEV_LOG_CODES=true   # o código aparece no log em vez de ir por e-mail
cargo run
```

`cargo test` usa o mesmo `DATABASE_URL` e cria um banco separado para cada teste.

Para publicar, use `server/docker-compose.yml` com as variáveis de `server/.env.example`. O servidor roda em **uma réplica só**: os eventos em tempo real ficam na memória do processo.

As mensagens trafegam por HTTPS, mas ficam legíveis no banco. A criptografia de ponta a ponta ainda não existe.

## App

Sem endereço de servidor, o app abre com dados fictícios. Para conectar:

```sh
cd android
./gradlew installDebug -Pphup.apiUrl=http://10.0.2.2:8080   # emulador e servidor no mesmo computador
```

Fora do emulador, o endereço precisa ser HTTPS. No GitHub Actions, ele vem da variável `PHUP_API_URL`. A cada mudança em `android/` na `main`, os testes rodam e o APK sai no artefato `phup-debug`.

## Etapas

1. App navegável com dados fictícios (pronto)
2. Login e conversa de texto entre duas pessoas, em tempo real (pronto, falta publicar o servidor)
3. Notificações, fotos e áudios
4. Grupos e Momentos
5. Chamadas

As fontes Figtree e Gabarito são distribuídas sob a SIL Open Font License (`android/LICENSE-*.txt`).
