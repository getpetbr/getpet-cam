# GetPet Cam — app do motorista + painel da Central

## Como funciona
**App do motorista (Android 8+):**
- Login com e-mail e senha criados pela Central no painel.
- GRAVAR (verde) começa pela câmera traseira. Durante a gravação aparecem a bolinha verde com data, hora e tempo,
  o botão INVERTER CÂMERA (troca sem parar o vídeo) e o PARAR DE GRAVAR (pede confirmação SIM/NÃO).
- Continua gravando com o app minimizado (WhatsApp, GPS).
- Marca d'água no canto inferior esquerdo do vídeo: logo GetPet + data e hora exata + motorista + veículo e placa.
- Vídeo em trechos de 10 min, enviados sozinhos para a nuvem e apagados do celular depois do envio.
- Durante a gravação, avisa a Central a cada 1 min (status) e manda uma foto a cada 30 s (mosaico ao vivo).

**Painel da Central (navegador, computador ou celular):**
- **Ao vivo:** todos os motoristas com 🟢 gravando / 🟠 sem sinal / ⚪ app aberto / desligado,
  foto de cada celular gravando atualizada a cada 30 s, câmera em uso, bateria, vídeos pendentes, último sinal.
- **Vídeos:** busca por período e motorista, assistir no painel e baixar, com a data em que cada vídeo será apagado.
- **Motoristas:** criar acesso (a equipe digita a senha ou deixa o painel gerar; o login sai do nome) e enviar a mensagem pelo WhatsApp,
  editar nome/veículo/placa, desativar, gerar novo acesso (quando o motorista esquece a senha).
- **Equipe** (só administradores): incluir e remover pessoas da Central.

Guarda: **90 dias** na nuvem (regra do passo 6). Vídeo de ocorrência: baixe e guarde fora antes de vencer.

---

## PARTE 1 — Firebase (uma vez, ~30 min)
1. **Projeto:** console.firebase.google.com › Criar projeto › `getpet-cam` (Analytics pode ficar desligado).
2. **App Android:** na página do projeto, ícone Android › pacote `br.com.getpet.cam` › Registrar ›
   baixe o **google-services.json** › pule o resto.
3. **App Web (para o painel):** na página do projeto, ícone **</>** › apelido `painel` › Registrar.
   Copie o bloco `const firebaseConfig = { ... }` que aparece (guarde num bloco de notas).
4. **Login:** Authentication › Vamos começar › **E-mail/senha** › Ativar.
5. **Banco:** Firestore Database › Criar banco de dados › `southamerica-east1` › modo de produção.
   Aba **Regras** › apague tudo › cole `firebase/firestore.rules` › Publicar.
6. **Arquivos:** Storage › Vamos começar (pede o plano **Blaze**; cadastre o cartão e crie alerta de orçamento) ›
   `southamerica-east1` › modo de produção. Aba **Regras** › cole `firebase/storage.rules` › Publicar.
   Se aparecer um aviso pedindo permissão para o Storage consultar o Firestore, clique em **Conceder/Permitir**.
   **Duas regras de ciclo de vida** — console.cloud.google.com › Cloud Storage › Buckets › seu bucket › aba **Ciclo de vida**:
   - Regra 1 (economia, ~80% mais barato): Adicionar regra › **Definir classe de armazenamento como Coldline** ›
     condições: **Idade = 1 dia** e **O nome do objeto corresponde ao prefixo** `videos/` › Criar.
     (só os vídeos; as fotos ao vivo em `live/` ficam na classe normal, porque são trocadas a cada 30 s)
   - Regra 2 (90 dias): Adicionar regra › **Excluir objeto** › condição **Idade = 90 dias** › Criar.
7. **Primeiro administrador (você):**
   - Authentication › Usuários › Adicionar usuário › seu e-mail e uma senha.
   - Firestore Database › Dados › **+ Iniciar coleção** › ID `equipe` › ID do documento: **seu e-mail em minúsculas** ›
     campos: `nome` (string) = seu nome · `papel` (string) = `admin` › Salvar.
   O resto da equipe e todos os motoristas você cria depois pelo painel.

## PARTE 2 — Publicar o painel (Netlify, ~5 min)
1. Abra `painel/config.js` no Bloco de Notas e cole os valores do passo 3 da Parte 1
   (apiKey, authDomain, projectId, storageBucket, messagingSenderId, appId). Salve.
   (Se pular isso, o painel pede a configuração na primeira vez em cada computador.)
2. Entre em **app.netlify.com/drop** com sua conta e arraste a pasta **painel** inteira.
3. O Netlify mostra o endereço (ex.: `https://xxxx.netlify.app`). Em Site configuration › Change site name,
   troque para algo como `getpet-central`. Esse é o endereço do painel.
4. Abra o endereço e entre com o login de administrador do passo 7.
   Para atualizar o painel no futuro: Deploys › arraste a pasta de novo.

## PARTE 3 — Gerar o app (GitHub, ~15 min)
1. github.com › New repository › `getpet-cam` › **Private** › Create.
2. Descompacte o zip, entre na pasta **GetPetCam**, clique em "uploading an existing file" e arraste
   **tudo o que está dentro** dela › Commit changes.
3. A pasta `.github` costuma ficar de fora (é oculta): Add file › Create new file › nome
   `.github/workflows/build-apk.yml` › cole o conteúdo do arquivo de mesmo nome › Commit changes.
4. Settings › Secrets and variables › Actions › New repository secret › nome `GOOGLE_SERVICES_JSON` ›
   cole o conteúdo inteiro do google-services.json › Add secret.
5. Actions › "Gerar APK GetPet Cam" › Run workflow. ✅ verde: baixe **GetPetCam-apk** em Artifacts.
   ❌ vermelho: copie as linhas vermelhas do log e envie para correção.
6. Suba o `app-debug.apk` no Google Drive, gere um link de compartilhamento e cole em `linkApp`
   no `painel/config.js` (e publique o painel de novo). Assim a mensagem de acesso já leva o link do app.

## PARTE 4 — Primeiro motorista e teste
1. No painel › **Motoristas** › + Novo motorista › nome, veículo, placa, WhatsApp e senha (ou em branco para o painel gerar) › Criar acesso.
2. **Enviar pelo WhatsApp** (ou Copiar mensagem). A senha só aparece nessa hora.
3. No celular: instalar o APK (permitir "apps desconhecidos"; no Play Protect: Mais detalhes › Instalar mesmo assim),
   entrar com o login, liberar economia de bateria, câmera, microfone e notificações.
4. GRAVAR. No painel › **Ao vivo**: em até 1 min o motorista fica 🟢 e a foto aparece em até 30 s.
5. Inverter a câmera 2 vezes; usar WhatsApp; apagar a tela 1 min. O painel deve continuar 🟢.
6. Gravar mais de 11 min e parar (SIM). Painel › **Vídeos** › hoje: 2 trechos › Assistir.
   Conferir logo, data/hora, motorista, veículo/placa, áudio e a troca de câmera.

## Custo estimado da nuvem (Coldline + 90 dias, 6 h/dia gravando)
- 1 carro ~R$ 10/mês · 5 carros ~R$ 50/mês · 10 carros ~R$ 100/mês (estimativa; sobe até o 3º mês e estabiliza).
- Assistir/baixar: centavos por vídeo. Alerta de orçamento sugerido no piloto: R$ 50.

## Consumo e limites
- Vídeo ~0,45 GB por hora (720p a 1 Mbps) + fotos ao vivo ~5 MB por hora, no plano de dados do celular.
  Para enviar vídeo só no Wi-Fi: `SOMENTE_WIFI = true` em `UploadWorker.kt` (as fotos ao vivo continuam).
- Corte de ~1 s entre trechos de 10 min; troca de câmera com piscada de menos de 1 s no mesmo arquivo.
- iPhone não é compatível (o iOS não deixa gravar em segundo plano).
- Chamada de vídeo no celular pausa a câmera; o app tenta retomar por até 1 min.
- Se o celular não suportar foto + vídeo ao mesmo tempo, o app grava só o vídeo (sem foto no mosaico).
- O painel não troca senha de quem já tem acesso: use "Novo acesso" (gera login novo e desativa o antigo).
