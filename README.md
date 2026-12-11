# axelor-expense-ai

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
cd /home/audaxis/Documents/axelor/Chaima/axelor-expense-ai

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
curl -s -X POST http://localhost:8080/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"Liste les détails des notes de frais"}'
```

Les outils MCP sont découverts automatiquement au démarrage. Les réponses ne doivent contenir que des données obtenues via ces outils.
