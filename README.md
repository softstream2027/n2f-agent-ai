# n2f-agent-ai

Agent Spring AI pour consulter les données Axelor via un serveur MCP Streamable HTTP.

## Prérequis

- Java 17
- Maven
- Serveur MCP disponible sur `http://localhost:3000/mcp`
- Clé API Groq/OpenAI compatible

## Démarrage du serveur MCP

Depuis le projet du serveur MCP :

```bash
cd /home/audaxis/Documents/axelor/Chaima/n2f-mcp-server
export AXELOR_BASE_URL="https://votre-instance-axelor"
export AXELOR_USERNAME="votre-utilisateur"
export AXELOR_PASSWORD="votre-mot-de-passe"
docker-compose up -d --build
```

Ne placez aucun mot de passe ou clé API dans le dépôt Git. Utilisez les variables d’environnement.

## Vérifier le serveur MCP

```bash
curl -fsS http://localhost:3000/health
```

## Démarrer l’application Spring

```bash
cd /home/audaxis/Documents/axelor/Chaima/n2f-agent-ai

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export AI_API_KEY="votre-clé-api"
export AXELOR_MCP_URL="http://localhost:3000"
export AXELOR_MCP_ENDPOINT="/mcp"
export EXPENSE_TOOL_NAME="search_expenses,search_expense_lines"

mvn spring-boot:run
```

## Tester

```bash
curl -s -X POST http://localhost:3001/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"Liste les détails des notes de frais"}'
```

Les outils MCP sont découverts automatiquement au démarrage. Les réponses ne doivent contenir que des données obtenues via ces outils.

## Docker

Build and run the application with Docker Compose:

```bash
cp .env.example .env
```

Then set the API key in `.env`:

```dotenv
AI_API_KEY=votre-clé-api
AXELOR_MCP_URL=http://host.docker.internal:3000
```

Docker Compose reads `.env` automatically, so no `export` is needed:

```bash
docker compose up --build -d
```

The `.env` file is ignored by Git and must not be committed. For `mvn spring-boot:run`, `.env` is not loaded automatically by Spring Boot; set `AI_API_KEY` in the terminal or IDE environment.

The Compose configuration uses:

- Docker Hub namespace: `softstream2027`
- Image name: `n2f-agent-ai`
- Default image: `softstream2027/n2f-agent-ai:latest`
- Application port: `3001`

To run a published image without rebuilding locally:

```bash
cp .env.example .env
# Edit AI_API_KEY in .env
docker compose pull
docker compose up -d
curl -s -X POST http://localhost:3001/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"Liste les détails des notes de frais"}'
```

Stop the container with:

```bash
docker compose down
```

## GitHub Actions / Docker Hub

The workflow `.github/workflows/docker-publish.yml` builds the image on pull requests and pushes it to Docker Hub for `main` branch pushes and `v*` tags.

Add this GitHub repository secret:

- `DOCKERHUB_TOKEN`: Docker Hub access token

The Docker Hub username is the namespace `softstream2027` configured in the workflow. Published tags include `latest`, branch/tag names, and the commit SHA.
