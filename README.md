# Phup

App de conversas da Kobbo.

- `android/`: app em Kotlin com Jetpack Compose
- `crypto/`: criptografia de ponta a ponta em Rust, com OpenMLS; roda dentro do app
- `server/`: servidor em Rust, com Axum e PostgreSQL

## Criptografia

- Cada aparelho cria as próprias chaves, e as secretas nunca saem dele. O servidor guarda só as públicas.
- Cada conversa é um grupo MLS (RFC 9420) com exatamente dois aparelhos. As chaves são trocadas a cada 7 dias ou 500 mensagens.
- O servidor é uma fila: guarda o envelope cifrado e o apaga quando ele chega. **O histórico existe só no aparelho**, em SQLite.
- Uma conta fica em um aparelho por vez. Entrar em outro encerra o anterior, avisa os contatos e reenvia o que ele não tinha recebido.
- O código de segurança, no topo da conversa, mostra se alguém trocou as chaves no caminho.

O que ela não cobre:

- O servidor sabe quem conversa com quem, quando e o tamanho aproximado das mensagens.
- O banco do aparelho não tem senha própria: depende do bloqueio de tela e da proteção do Android.
- Não há cópia de segurança. Perder o aparelho é perder as conversas.
- O projeto não passou por auditoria externa.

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

## App

Para compilar, além do Android SDK, é preciso ter o NDK e o Rust:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
cd android
./gradlew installDebug
```

O app usa o servidor de `phup.apiUrl`, em `android/gradle.properties`. Para outro endereço:

- `-Pphup.apiUrl=http://10.0.2.2:8080`: servidor neste computador, visto pelo emulador
- `-Pphup.apiUrl=`: sem servidor, com dados fictícios

Fora do emulador, o endereço precisa ser HTTPS. A cada mudança em `android/` ou `crypto/` na `main`, os testes rodam e o APK sai no artefato `phup-debug`.

## Etapas

1. App navegável com dados fictícios (pronto)
2. Login e conversa de texto entre duas pessoas, em tempo real (pronto), com criptografia de ponta a ponta
3. Notificações, fotos e áudios
4. Grupos e Momentos
5. Chamadas

As fontes Figtree e Gabarito são distribuídas sob a SIL Open Font License (`android/LICENSE-*.txt`).
