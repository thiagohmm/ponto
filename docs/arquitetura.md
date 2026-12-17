# Arquitetura — visão geral

> ⚠️ Mudou a arquitetura (novo serviço, novo banco, nova integração)? Atualize este arquivo e os diagramas [01](diagramas/01-contexto.puml), [02](diagramas/02-containers.puml) e [03](diagramas/03-backend-camadas.puml) no mesmo PR.

## O que é o Ponto, em uma frase

Um controle de jornada ("cartão de ponto") brasileiro — dia, entrada, saída, justificativa — que funciona **no terminal** e **no navegador**, com PostgreSQL atrás de tudo, distribuído como **um único JAR Java 25**.

## A ideia central que um dev júnior precisa entender

**Um só núcleo, duas portas de entrada.**

```
terminal (menu CLI)  ──┐
                       ├──> PontoApplication ──> PostgreSQL
navegador (React SPA) ─┘
```

- O código de negócio (calcular saldo, avisar sobre par sobreposto, feriados) mora **uma vez só**, na fachada `ponto.bootstrap.PontoApplication` (Composition Root).
- O menu do terminal (`adapter/in/cli/App.java`) e a API HTTP (`adapter/in/web/Web.java`) são apenas "apresentação": formatação, perguntas ao usuário, JSON.
- Por isso qualquer regra nova aparece nos dois lugares de graça — e por isso a regra de ouro: **lógica de negócio nunca vai para um adaptador de entrada**.

## Decisões de arquitetura (e o porquê)

| Decisão | Por quê |
|---|---|
| **Monólito em um JAR** | Aplicação pessoal: um comando (`./ponto` ou `./ponto --serve`) roda tudo. Sem rede externa — o calendário de feriados é código (`domain/model/timesheet/Holidays.java`). |
| **Arquitetura Hexagonal (Ports & Adapters + CQRS)** | `domain` e `application` (`port.in`, `port.out`, `usecase`) são 100% livres de SQL, Javalin, MinIO e Ollama. `bootstrap.PontoApplication` atua como Composition Root sem container de DI, e `HexagonalArchitectureTest` valida as fronteiras automaticamente no CI. |
| **Uma conexão JDBC, um `lock`** | Todos os escopos de empresa compartilham a mesma conexão e um objeto de trava. Simples e correto para uma pessoa usuária. |
| **`companyId` explícito na web** | Cada aba do navegador lembra a própria empresa (`sessionStorage`) sem mexer na preferência do terminal. O backend cria um escopo `PontoApplication.forCompany(id)` por requisição. |
| **Empresas como partições** | Empresa é uma partição dos dados do mesmo usuário, **não** um tenant com autorização independente. O schema garante isso com `company_id` + FKs compostas. |
| **PWA + offline shell** | `web/public/sw.js` cacheia a casca para instalar como app; dados continuam vindo da API quando há rede. |
| **Anexos fora do banco** | Notas e cartões kanban têm arquivos; os metadados ficam em `note_file`/`kanban_card_file` e os bytes vão para MinIO/S3 através de uma fila (`object_job`) com retries. |
| **Cofre zero-knowledge** | Las passwords são seladas **en el browser** (PBKDF2-SHA256 + AES-256-GCM): o server guardan base64 opaqueos, un salt, un iteration count e un verifier, **jamai** plaintext, hint ou "usado recently". Por isso no existe "forgot master password" — e por isso `VaultStore` não importane cipher ni plaintext model. |
| **Empresas como tags dentro del cofre** | One master password opens **every** company's credential; `vault_item.company_id` is a filter the server can use, not a cryptographic boundary. Una cofre per company would trap the boss with a password per laptop — the dangerous thing here is the forgotten password, not the curious admin. |

## O mapa dos pacotes (backend)

```
src/main/java/ponto/
├── Main.java               # ponto de entrada: --serve, --db, menu, --help
├── HealthCheck.java / Ver  # metadados e healthcheck
├── domain/                 # núcleo puro (sem frameworks):
│   ├── model/              #   records + regras, um subpacote por subdomínio:
│   │                       #   common (Str, Dur, Time, Parse, Cols, CacheDomain, Snippets),
│   │                       #   timesheet (Entry, BankRules, TimesheetRules, Holidays, Report…),
│   │                       #   notes / kanban / documents / vault / tickets / company / diario / search
│   └── exception/          #   Bad, NotFound, Conflict, NeedConfirm, VaultSealed, StorageFailure, Problema, Eof
├── application/            # casos de uso e contratos (sem frameworks):
│   ├── port/in/            #   CompanyScope + Commands/Queries CQRS, um subpacote por subdomínio
│   ├── port/out/           #   repositórios, ObjectStorePort, AiAssistPort, EmbeddingPort, Export, Tx, Cache
│   └── usecase/            #   Interactors CQRS implementando port.in via port.out
├── adapter/                # adaptadores de entrada e saída:
│   ├── in/web/             #   Web (Javalin), Auth, TrustedProxy, Json/Json3, *Routes
│   ├── in/cli/             #   App (menu CLI), In, Out
│   └── out/                #   persistence (PostgreSQL), storage (MinIO), ai (Ollama), export (PDF/XLS/CSV/VaultFile), cache
└── bootstrap/              # Composition Root: PontoApplication + uma classe de wiring por contexto (TimesheetWiring, …)
```

`ponto-tools` segue a mesma estrutura hexagonal em `ponto.tools.{shared,http,sql}` (unificando `SecretStorePort`, Keychain e `SecurityGuard`/`JsonMap`/`TokenUtil` em `ponto.tools.shared`).

Detalhes em [backend.md](backend.md).

**Sync**: ambos os clientes locais (ponto-http e ponto-sql) sincronizam com o Ponto via HTTP:
- ponto-http: `GET/PUT /api/http-client/collection` (RemoteSync + RemoteSyncPort)
- ponto-sql: `GET/PUT /api/sql-client/connections` (SqlRemoteSync + SqlRemoteSyncPort + SecretCrypto AES-256-GCM)

Os secrets do ponto-sql são criptografados com AES-256-GCM (chave derivada da senha do Ponto via HMAC-SHA256) antes de enviar ao servidor. No pull, são descriptografados localmente e armazenados no keychain do sistema.

## O mapa do frontend

```
web/src/
├── main.tsx / App.tsx   # rotas, providers, shell (sidebar + abas)
├── api.ts               # único lugar que fala com /api/*
├── Auth.tsx             # login, cookie, guarda RequireAuth
├── Company.tsx          # empresa ativa por aba (sessionStorage)
├── vault/               # crypto (WebCrypto) + generator, strength, duplicates,
│                        #   clipboard, auto-lock, backup file, Vault.tsx (hook)
├── pages/               # uma aba = um arquivo (lazy loading)
└── ui/                  # Confirm, Unsaved, Connection, ícones
```

Detalhes em [frontend.md](frontend.md).

## Diagramas

- Visão macro: ![Contexto](diagramas/img/contexto.svg)
- Por dentro do JAR e do host: ![Contêineres](diagramas/img/containers.svg)
- Camadas do backend: ![Camadas](diagramas/img/backend-camadas.svg)

## Onde cada coisa mora (cheat sheet)

| Quero mudar… | Arquivo(s) | Cuidado com |
|---|---|---|
| Uma regra de saldo/banco de horas | `domain/model/timesheet/BankRules.java`, `application/usecase/timesheet/*` | Testes em `test/` |
| Um endpoint HTTP | `adapter/in/web/Web.java` ou `adapter/in/web/*Routes.java` | Atualizar `web/src/api.ts` + `types.ts` |
| Uma página do web | `web/src/pages/*.tsx` | Tipos e textos de acessibilidade |
| Schema do banco | `adapter/out/persistence/Migrations.java` | Versão + migração in-place + deploy com snapshot |
| Feriados | `domain/model/timesheet/Holidays.java` | Não precisa internet — teste no ano seguinte |
| Deploy | `deploy/` | Ler `deploy/README.md` antes |
