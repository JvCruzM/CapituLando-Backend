# CapituLando — Backend

API do **CapituLando**, um escritório literário para escrever e organizar livros, personagens e universos. Este repositório cuida da autenticação, das regras de negócio, do armazenamento dos dados e dos backups de cada conta.

A interface está no repositório [CapituLando-Frontend](https://github.com/JvCruzM/CapituLando-Frontend).

## Funcionalidades

- Cadastro com confirmação de e-mail, login com JWT e recuperação de senha.
- Gerenciamento de livros, capítulos, rascunhos, personagens e relacionamentos.
- Enciclopédia de raças, criaturas, itens, locais, organizações e regras, com vínculos por livro.
- Eventos ligados a capítulos e locais, participantes e membros de organizações.
- Persistência de metas, ideias, universo, timeline, perfil e preferências.
- Sincronização com controle de revisão para identificar conflitos entre sessões.
- Exportação e restauração de backups, com isolamento dos dados por conta.
- Migrações automáticas do banco e validação dos vínculos entre registros.

## Tecnologias

Java 21, Spring Boot 4, Spring Security, Spring Data JPA/Hibernate, PostgreSQL, Flyway e Maven Wrapper. Os testes utilizam JUnit, Mockito, H2 e PostgreSQL.

## Requisitos

- JDK 21 instalado e `JAVA_HOME` configurado.
- PostgreSQL disponível; a integração contínua utiliza PostgreSQL 18.
- Um banco criado e um usuário com permissão para aplicar as migrações.
- Servidor SMTP para enviar os e-mails de confirmação e recuperação. A configuração de exemplo utiliza Gmail com senha de aplicativo.

O Maven Wrapper está incluído; não é necessário instalar o Maven separadamente. Execute os comandos a partir da raiz deste repositório.

## Configuração

Copie o arquivo de exemplo no PowerShell:

```powershell
Copy-Item .env.example .env
```

Preencha o `.env` com as configurações do seu ambiente:

| Variável | Finalidade | Exemplo ou padrão |
| --- | --- | --- |
| `NEON_JDBC_URL` | Conexão JDBC com PostgreSQL | `jdbc:postgresql://localhost:5432/capitulando` |
| `NEON_MIGRATION_JDBC_URL` | Conexão utilizada pelo Flyway | Mesmo endereço local; no Neon, use a conexão direta |
| `NEON_DB_USERNAME` | Usuário do banco | `capitulando` |
| `NEON_DB_PASSWORD` | Senha do banco | Preencher conforme o ambiente |
| `APP_FRONTEND_URL` | Origem do frontend e destino dos links de e-mail | `http://localhost:3000` |
| `APP_JWT_SECRET_BASE64` | Chave de assinatura dos tokens | Chave aleatória de pelo menos 32 bytes, em Base64 |
| `APP_JWT_ISSUER` | Identificador do emissor dos tokens | `capitulando-api` |
| `APP_JWT_ACCESS_TOKEN_TTL` | Validade do token de acesso | `PT1H` — 1 hora |
| `APP_AUTH_EMAIL_VERIFICATION_TTL` | Validade do link de confirmação | `PT24H` — 24 horas |
| `APP_AUTH_PASSWORD_RESET_TTL` | Validade do link de recuperação | `PT1H` — 1 hora |
| `MAIL_FROM` | Endereço remetente | Endereço autorizado pelo servidor SMTP |
| `GMAIL_USERNAME` | Usuário de autenticação SMTP | E-mail da conta utilizada para envio |
| `GMAIL_APP_PASSWORD` | Senha de autenticação SMTP | Senha de aplicativo no Gmail |
| `SMTP_HOST` | Servidor de e-mail | `smtp.gmail.com` |
| `SMTP_PORT` | Porta SMTP com STARTTLS | `587` |

As durações seguem o formato ISO-8601. `APP_FRONTEND_URL` aceita origens separadas por vírgula; a primeira é utilizada nos links enviados por e-mail.

Para gerar a chave JWT no PowerShell:

```powershell
$bytes = New-Object byte[] 32
$generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$generator.GetBytes($bytes)
[Convert]::ToBase64String($bytes)
$generator.Dispose()
```

Copie o resultado para `APP_JWT_SECRET_BASE64`. O `.env` contém configurações privadas e não deve ser commitado; o `.env.example` deve ser versionado.

## Executar em desenvolvimento

```powershell
.\mvnw.cmd spring-boot:run
```

A API estará em **http://localhost:8080**. Para verificar a disponibilidade, acesse **http://localhost:8080/actuator/health**.

No Linux/macOS, utilize `./mvnw` no lugar de `.\mvnw.cmd`. Se necessário, dê permissão de execução com `chmod +x mvnw`.

O Flyway aplica as migrações de `src/main/resources/db/migration/` na inicialização. O Hibernate valida o esquema. Preserve as migrações já aplicadas; para alterações, crie uma nova versão. Bancos antigos sem histórico do Flyway precisam de conferência do esquema antes de estabelecer um baseline.

## Comunicação com o frontend

Inicie também o frontend e configure nele `NEXT_PUBLIC_API_BASE_URL=http://localhost:8080`. Para usar a aplicação, crie uma conta, confirme o e-mail recebido e faça login.

As rotas de conteúdo exigem `Authorization: Bearer <token>`. Os principais grupos são:

| Rotas | Responsabilidade |
| --- | --- |
| `/auth` | Cadastro, confirmação, login, recuperação, troca de e-mail e identificação da conta |
| `/stories` e `/stories/{id}/chapters` | Livros e textos |
| `/characters` e `/stories/{id}/character-relationships` | Fichas e relacionamentos |
| `/races`, `/creatures`, `/items` e `/profiles` | Recursos do universo e perfil |
| `/workspace` | Documentos da interface, preferências e recuperação da escrita |
| `/world/{kind}` | Recursos estruturados de mundo, eventos, ideias, metas e vínculos |
| `/backup` | Exportação, restauração e remoção do conteúdo da conta |

O workspace recebe documentos com `revision` e `value`; revisões desatualizadas retornam HTTP 409. A restauração de um backup substitui o conteúdo da conta em uma transação e remapeia os identificadores. Credenciais e sessões não entram no backup.

## Testes

Os testes unitários utilizam **JUnit e Mockito**. Todos os métodos de teste unitário dos serviços incluem stubbing explícito e verificação de mocks, conforme o requisito da atividade. O serviço testado permanece real.

- `@Mock` e `@InjectMocks` fornecem dependências simuladas ao serviço; `when(...).thenReturn(...)` e `thenAnswer(...)` preparam respostas controladas.
- `doNothing().when(...)` explicita os stubs de métodos sem retorno, como envio de e-mail e operações delegadas.
- `verify(...)`, `never()` e `verifyNoInteractions(...)` conferem chamadas esperadas e a ausência de efeitos indevidos; `ArgumentCaptor` inspeciona os dados enviados à persistência.
- `StoryStatusServiceTest` configura e verifica um mock estático do catálogo `StoryStatus.values()`, fechado ao terminar o teste.
- Casos de validação que encerram a execução antes de consultar dependências foram agrupados com controles válidos da mesma operação. Após verificar o controle válido, o histórico de chamadas é limpo e o teste confirma que a entrada inválida não gera novas interações. As verificações de hash estão junto ao teste de emissão e persistência do token.

Cada entrada dos testes parametrizados utiliza o mesmo preparo de stubs e as mesmas verificações de mocks. Os testes de integração mantêm seu propósito de validar componentes reais em conjunto.

Para executar somente os testes unitários dos serviços, sem banco ou servidor:

```powershell
.\mvnw.cmd "-Dtest=*ServiceTest" test
```

Para executar os testes unitários e de integração com H2:

```powershell
.\mvnw.cmd clean test
```

Para incluir os testes de migrações e persistência em PostgreSQL, crie um **banco local descartável, exclusivo para os testes**, e configure:

```powershell
$env:TEST_DATABASE_URL = "jdbc:postgresql://127.0.0.1:5432/capitulando_test"
$env:TEST_DATABASE_USERNAME = "capitulando_test"
$env:TEST_DATABASE_PASSWORD = "senha_do_banco_de_testes"
.\mvnw.cmd clean verify
```

Os testes PostgreSQL são habilitados por `TEST_DATABASE_URL` e aceitam apenas endereços locais. Sem essa configuração, eles são ignorados. Os testes de navegador ficam no frontend e iniciam a API com um banco e um servidor de e-mail de teste.

## Gerar e executar a aplicação

```powershell
.\mvnw.cmd clean package
java -jar target/capitulando-0.0.1-SNAPSHOT.jar
```

Também existe o `Dockerfile.vercel` para gerar uma imagem Java. Para construir:

```powershell
docker build -f Dockerfile.vercel -t capitulando-backend .
```

Configure as variáveis de ambiente no serviço de hospedagem e utilize um banco acessível por ele. A imagem aceita a variável `PORT`, com padrão `8080`.

## Estrutura

```text
src/main/java/br/com/capitulando/
  config/         Configuração da aplicação e segurança
  controller/     Endpoints HTTP
  dto/            Dados de entrada e saída da API
  model/          Entidades persistidas
  repository/     Acesso ao banco
  security/       Autenticação e tokens
  service/        Regras de negócio
src/main/resources/
  application.properties
  db/migration/   Migrações do Flyway
src/test/         Testes e configurações de teste
.github/workflows/ Verificações automáticas no GitHub
```
