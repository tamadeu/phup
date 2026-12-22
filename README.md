# Phup

App de conversas da Kobbo.

- `android/`: app em Kotlin com Jetpack Compose. Por enquanto usa dados fictícios em memória (`FakeChatRepository`).
- `server/` (a criar): backend em Rust.

## Rodar o app

Abra a pasta `android/` no Android Studio, ou:

```sh
cd android
./gradlew installDebug
```

A cada push na `main`, o GitHub Actions roda os testes e gera o APK (artefato `phup-debug`).

## Etapas

1. App navegável com dados fictícios
2. Login e conversa de texto entre duas pessoas, em tempo real
3. Notificações, fotos e áudios
4. Grupos e Momentos
5. Chamadas

As fontes Figtree e Gabarito são distribuídas sob a SIL Open Font License (`android/LICENSE-*.txt`).
