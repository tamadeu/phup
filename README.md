# Phup

App de conversas da Kobbo.

- `android/`: app em Kotlin com Jetpack Compose
- `crypto/`: criptografia de ponta a ponta em Rust, com OpenMLS; roda dentro do app
- `server/`: servidor em Rust, com Axum e PostgreSQL

## Criptografia

- Cada aparelho cria as próprias chaves, e as secretas nunca saem dele. O servidor guarda só as públicas.
- Cada conversa usa um grupo MLS (RFC 9420) com um aparelho de cada pessoa. As chaves são trocadas a cada 7 dias ou 500 mensagens.
- Esse grupo de chaves nunca muda por dentro. Quando alguém entra, sai ou troca de aparelho, o servidor aposenta o atual, e a próxima mensagem já sai em um novo. Quem entra não abre o que veio antes, e quem sai não abre o que vem depois.
- O nome do grupo viaja dentro das mensagens cifradas. O servidor conhece só os participantes, no máximo 50.
- O servidor é uma fila: guarda o envelope cifrado e o apaga quando ele chega. **O histórico existe só no aparelho**, em SQLite.
- Fotos e áudios são cifrados no aparelho com uma chave própria (AES-256-GCM), que viaja dentro da mensagem. O servidor guarda os bytes cifrados até todas as pessoas da conversa baixarem, por no máximo 30 dias.
- Um arquivo (até 100 MB) vai do mesmo jeito, em partes de 2 MB, para uma falha de rede não recomeçar tudo. Até 10 MB ele baixa sozinho; acima disso, espera um toque.
- A localização em tempo real começa com uma mensagem cifrada, que leva uma chave própria. As posições seguintes não são mensagens: cada uma substitui a anterior no servidor, cifrada com essa chave, e some depois do prazo. O caminho percorrido não fica guardado.
- Stickers e GIFs da galeria ou do teclado vão como as fotos. Um GIF da busca é diferente: o Klipy exige que cada aparelho o carregue direto dele, então a mensagem cifrada leva só o endereço, e quem abre a conversa mostra o próprio IP ao Klipy. O app recusa endereços de qualquer outro lugar.
- A prévia de um link é montada pelo aparelho de quem manda e vai dentro da mensagem cifrada. O servidor não vê o link, e quem recebe não visita a página. O site conhece o endereço IP de quem escreveu o link, e dá para desligar isso em Você > Privacidade.
- Um contato da agenda vai com o nome e o número que a pessoa escolheu, e nada mais.
- Conversas fixadas, listas e vínculos com contatos do celular ficam só no aparelho e no backup cifrado. O app não pede a permissão de ler a agenda: o Android entrega só o contato escolhido, e o app copia só o nome.
- Favoritos, conversas silenciadas e avisos personalizados também ficam só no aparelho e no backup cifrado, menos os sons, que são de cada celular. O servidor acorda o aparelho do mesmo jeito, e é o app que decide se avisa.
- Fotos de perfil e de grupo também viajam dentro das mensagens cifradas. O servidor não guarda nenhuma, então ela precisa ser escolhida de novo em um aparelho novo. Só recebe a sua foto quem já recebeu alguma mensagem sua.
- Um Momento sobe cifrado uma vez só, e a chave dele vai em uma mensagem para cada pessoa escolhida. O servidor guarda a foto por 24 horas e sabe quem publicou, mas não o que é nem quem a chave alcança por ali.
- Respostas e reações também são mensagens cifradas. A mensagem agendada espera no aparelho, que a cifra e envia na hora marcada: o servidor não sabe que ela existe, e por isso o celular precisa estar ligado e com internet.
- Chamadas de voz e vídeo são combinadas por mensagens cifradas, que levam a impressão digital das chaves do som e da imagem. Os dois vão cifrados (DTLS-SRTP) direto entre os dois aparelhos ou, quando a rede não deixa, pelo coturn, que os repassa sem conseguir ver nem ouvir. Se vão direto, cada aparelho conhece o endereço IP do outro.
- Em uma chamada em grupo, cada par de aparelhos tem a própria conexão, cifrada como nas chamadas a dois, e nada passa por um servidor de mídia. Por isso cabem até 8 pessoas em voz e 4 com vídeo. As mensagens que combinam as conexões vão para o grupo inteiro: o aparelho de quem não entrou também as recebe, e nelas estão os endereços IP de quem entrou. O app não os mostra.
- Apagar para todos é um pedido cifrado, que o app de quem recebeu cumpre. Quem já viu a mensagem pode ter guardado uma cópia.
- As fotos são regravadas antes de sair, sem localização nem outros dados da câmera.
- A conversa consigo não usa o servidor: fica só no aparelho e funciona sem internet.
- Uma conta fica em um aparelho por vez. Entrar em outro encerra o anterior, avisa os contatos e reenvia o que ele não tinha recebido.
- O código de segurança, no topo da conversa ou em cada pessoa do grupo, mostra se alguém trocou as chaves no caminho. No perfil ele vira um desenho (`ui/Seal.kt`), igual nos dois celulares: a conta que leva dos números ao desenho não pode mudar entre versões.

O que ela não cobre:

- O Google sabe quando o aparelho recebe um aviso.
- Pelo tamanho e pela sequência das mensagens, o servidor pode perceber que houve uma chamada, e o coturn vê os endereços IP, a hora, a duração e a quantidade de dados das que passam por ele, o que revela se houve vídeo.
- O servidor sabe que alguém mostra a localização, a quem e por quanto tempo, mas não onde.
- Os mapas vêm do OpenFreeMap (dados do OpenStreetMap), que vê o endereço IP e a região pedida, sem saber de quem é a localização.
- O servidor sabe quem conversa com quem, quem está em cada grupo, quando e o tamanho aproximado das mensagens.
- Quem está no grupo é o servidor que diz. Um servidor mal-intencionado poderia incluir alguém, mas não em segredo: a pessoa aparece na lista e em um aviso na conversa.
- O banco do aparelho não tem senha própria: depende do bloqueio de tela e da proteção do Android.
- Sem o backup ligado, perder o aparelho é perder as conversas. As fotos, os áudios e os arquivos delas nunca entram no backup.
- O servidor pode apagar o backup ou devolver um mais antigo, mas não abri-lo nem alterá-lo. A proteção depende da força da senha.
- O projeto não passou por auditoria externa.

## QR code

Cada pessoa tem o seu em Você > Meu QR code. Ele leva só o endereço `https://phup.kobbo.com.br/u/usuario`. Lido dentro do app, já abre a conversa. Lido pela câmera do celular, abre essa página, que chama o app por `phup://u/usuario`; aí o app pergunta antes, porque qualquer site pode ter um endereço desses. Nos dois casos quem abre a conversa é o mesmo pedido de quando se digita o usuário, então a aprovação do guardião continua valendo.

## Backup

É opcional e fica em Você > Backup. O histórico de texto é compactado e cifrado no aparelho com uma chave aleatória (AES-256-GCM). Essa chave vai junto, trancada por outra que sai da senha com Argon2id (64 MB, 3 passadas). O servidor guarda uma cópia por conta, de até 20 MB, e nunca recebe a senha: se ela for esquecida, a cópia não abre.

O app repete a cópia uma vez por dia, quando está aberto, e oferece a restauração ao entrar em um aparelho novo.

## Guardião

Quem tem menos de 16 anos só conversa depois que um adulto se vincula à conta como guardião. Dos 16 aos 18, o vínculo é opcional. O guardião aprova cada contato e cada grupo, e pode mudar de ideia depois. Ele não lê as mensagens, que seguem cifradas de ponta a ponta, e não vê o nome dos grupos, que o servidor também não conhece.

A regra depende da data de nascimento, lida de um documento pela Didit quando a variável `DIDIT_API_KEY` existe. As fotos passam pelo servidor sem serem gravadas, e a Didit recebe o pedido de não guardá-las. Sem a variável, o app não mostra nada disso, e enquanto a data estiver vazia a conta funciona como antes.

Com ela, o app pede o documento na criação da conta, e quem já usa o Phup confirma em Você > Idade e guardião. O pedido é só do app: o servidor ainda aceita contas sem idade confirmada. Antes de ligar em produção, desligue o uso dos dados para treinar modelos no painel da Didit, em Organization Settings > General > Privacy and data use: a política de privacidade promete isso, e a Didit deixa ligado por padrão.

Para testar um documento, sem banco e sem guardar nada:

```sh
cd server
DIDIT_API_KEY=... cargo run --example documento -- frente.jpg verso.jpg
```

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

### Painel de administração

Fica em `/admin`, no mesmo servidor, e só existe quando a variável `ADMIN_EMAILS` tem o e-mail de quem administra (vários, separados por vírgula). Cada um entra com um código enviado por e-mail, e a sessão dura 12 horas. Tirar o e-mail da variável encerra o acesso.

O painel mostra os números do serviço, as denúncias e as contas, e permite suspender, reativar e desconectar. Tudo o que é feito fica no Registro. O servidor não consegue ler as conversas, e o painel também não mostra com quem cada pessoa fala.

O código está em `server/admin`: React, Tailwind e os componentes do [shadcn/ui](https://ui.shadcn.com). O `Dockerfile` já o compila junto com o servidor. Para mexer nele:

```sh
cd server/admin
npm ci
npm run build                 # o servidor lê de ADMIN_DIR=admin/dist
npm run dev                   # ou com atualização na hora, em localhost:5173/admin
```

### Chamadas

`server/turn/docker-compose.yml` é o coturn, que liga dois aparelhos quando eles não se alcançam direto. Ele repassa o som e a imagem já cifrados. Publique como um serviço separado, com a variável `TURN_SECRET` (`openssl rand -hex 32`), e ponha **o mesmo valor** no servidor do Phup. Ajuste os endereços IP para os do seu servidor.

Cada lado manda no máximo 1,2 Mbps de vídeo. Uma hora de chamada com as duas câmeras, quando passa pelo coturn, usa até uns 2 GB do servidor, somando entrada e saída. Em grupo, cada pessoa divide esse mesmo teto entre as outras: com 4 câmeras, são até uns 4,5 GB por hora se todas passarem pelo coturn.

Libere no firewall 3478 (TCP e UDP) e 49160 a 49660 (UDP). Com o ufw:

```sh
sudo ufw allow 3478/tcp
sudo ufw allow 3478/udp
sudo ufw allow 49160:49660/udp
```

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

Fora do emulador, o endereço precisa ser HTTPS. A cada mudança em `android/` ou `crypto/` na `main`, os testes rodam e o APK sai no artefato `phup-apk`, e o pacote para o Google Play, em `phup-play-store`.

### Assinatura

O Android só instala uma versão por cima da outra se as duas tiverem a mesma assinatura. Crie a chave uma vez, guarde uma cópia em lugar seguro e nunca a coloque no repositório:

```sh
keytool -genkeypair -keystore phup.jks -alias phup -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Phup"
base64 -w0 phup.jks
```

No GitHub, em Settings > Secrets and variables > Actions, crie os segredos `PHUP_KEYSTORE_BASE64` e `PHUP_KEYSTORE_PASSWORD`.

### Envio à loja

Quando a ligação abaixo estiver feita, cada mudança em `android/` ou `crypto/` na `main` vai para o teste interno do Google Play. Para o público, só pelo botão: Actions > Publicar na loja > Run workflow, com a porcentagem das pessoas que recebem a versão, ou `pausar`. A primeira publicação precisa ser para todos (100).

O número da versão sobe sozinho. O nome (`versionName`) e as novidades, em `android/loja/novidades/pt-BR.txt`, mudam à mão.

Para ligar, uma vez só:

1. Crie o app no Play Console e envie a primeira versão à mão, no teste interno.
2. No [Cloud Shell](https://shell.cloud.google.com), com a conta dona do projeto no Firebase, rode:

   ```sh
   curl -fsSLO https://raw.githubusercontent.com/tamadeu/phup/main/android/loja/preparar-google.sh
   bash preparar-google.sh
   ```

3. Siga o que ele mostrar no fim: convidar a conta de serviço no Play Console, só para o Phup, com permissão para ver o app, publicar em testes e publicar em produção, e criar as variáveis `PLAY_ACCOUNT` e `PLAY_PROVIDER` no GitHub.

Não há senha guardada: o Google confere que o pedido vem da `main` deste repositório e dá um acesso de poucos minutos. Para desligar, apague `PLAY_PROVIDER`.

## Notificações

### Android

O Firebase só acorda o app. O aviso não leva texto, nome nem conversa: o app busca o envelope cifrado no nosso servidor e o abre no aparelho. O Google sabe que chegou algo e quando.

Uma conversa que não avisa ainda conta em um aviso único, sem som e sem ícone na barra. Ele existe porque o Firebase [passa a atrasar as mensagens](https://firebase.google.com/docs/cloud-messaging/android-message-priority) de um aparelho em que elas não resultam em avisos, e isso atrasaria também as chamadas e os favoritos.

1. No [console do Firebase](https://console.firebase.google.com), crie um projeto e adicione um app Android com o pacote `br.com.kobbo.phup`.
2. Baixe o `google-services.json` e coloque em `android/app/`. Ele identifica o projeto e pode ir para o repositório.
3. Em Configurações do projeto > Contas de serviço, gere uma chave privada. **Ela é secreta**: ponha o conteúdo em base64 na variável `FCM_SERVICE_ACCOUNT` do servidor.

### iPhone

O servidor manda à Apple sempre o mesmo texto, "Nova mensagem". Quem troca esse texto pela mensagem é o próprio aparelho, depois de buscá-la e abri-la. A Apple sabe que chegou algo e quando.

1. Em [Certificates, Identifiers & Profiles](https://developer.apple.com/account/resources/authkeys/list) > Keys, crie uma chave com o Apple Push Notifications service (APNs) e baixe o arquivo `.p8`. A Apple só deixa baixar uma vez.
2. **Ela é secreta**: ponha o conteúdo em base64 na variável `APNS_KEY` do servidor.
3. Preencha também `APNS_KEY_ID`, os 10 caracteres do nome do arquivo, e `APNS_TEAM_ID`, que aparece em Membership details.

## Etapas

1. App navegável com dados fictícios (pronto)
2. Login e conversa de texto entre duas pessoas, em tempo real (pronto), com criptografia de ponta a ponta
3. Notificações, fotos e áudios (pronto)
4. Grupos e Momentos (pronto)
5. Chamadas de voz e vídeo entre duas pessoas (pronto), depois em grupo
6. Arquivos e localização em tempo real (pronto)
7. Conversas fixadas, listas e contatos do celular (pronto)
8. Emojis, stickers e GIFs (pronto; a busca de GIFs precisa da variável `KLIPY_KEY`)

Os emojis em português vêm do Emojibase (licença MIT). Os stickers são desenhos próprios, gerados por `android/stickers/gerar.py`. As fontes Figtree e Gabarito são distribuídas sob a SIL Open Font License (`android/LICENSE-*.txt`).

## iPhone

Um código só para os dois celulares, com Compose Multiplatform. Em `android/app/src`:

- `commonMain`: o que é igual nos dois. Não use `java.*`, `android.*` nem `R` aqui; o que muda de um sistema para o outro é um `expect` (veja `ui/Platform.kt` e `media/Pictures.kt`).
- `main`: o que só existe no Android.
- `iosMain`: o que só existe no iPhone. A entrada em Swift e o projeto do Xcode ficam em `ios/`.

O app do iPhone entra na conta e conversa. Ainda faltam nele câmera e galeria, arquivos, agenda, localização, stickers, chamadas e avisos com o app fechado. Em um Mac com Xcode 26, Rust e Java 17:

```sh
ios/crypto.sh
cd ios && brew install xcodegen && xcodegen && open Phup.xcodeproj
```

Sem Mac, o workflow "iPhone" compila, sobe um servidor de teste, põe duas contas para conversar no simulador e guarda fotos do app aberto.
