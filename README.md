Vu votre connexion, je vous conseille Gemini plutôt qu'Ollama : rien à télécharger, et une offre gratuite permet de tester gemini-embedding-001.
developers.googleblog.com

1. Créez une clé dans Google AI Studio.

https://aistudio.google.com/api-keys
2. Modifiez le .env (remplacez les lignes existantes) :
GEMINI_API_KEY=AQ.....
EMBEDDING_API_KEY=AQ.....
EMBEDDING_BASE_URL=https://generativelanguage.googleapis.com/v1beta/openai
EMBEDDING_MODEL=gemini-embedding-001
EMBEDDING_DIMENSIONS=1536
SPRING_AI_OPENAI_EMBEDDING_EMBEDDINGSPATH=/embeddings
SPRING_AI_OPENAI_EMBEDDING_OPTIONS_DIMENSIONS=1536

Les deux dernières lignes adaptent Spring à l'adresse de Gemini et demandent des vecteurs de taille 1536. La même clé sert aussi à lire les justificatifs.

docker-compose stop agent
set -a; source .env; set +a
mvn spring-boot:run

export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH=$JAVA_HOME/bin:$PATH

sudo systemctl stop postgresql
sudo ss -ltnp | grep ':5432'


set -a; source .env; set +a
docker-compose up -d
docker-compose ps
mvn clean spring-boot:run
docker-compose logs --tail=50


read -rp "Identifiant Axelor: " AXELOR_USERNAME
read -srp "Mot de passe Axelor: " AXELOR_PASSWORD; echo
TOKEN=$(curl -sS http://localhost:3001/api/v1/auth/login \
  -H "X-API-Key: $AGENT_API_KEY" -H 'Content-Type: application/json' \
  --data "$(jq -n --arg username "$AXELOR_USERNAME" --arg password "$AXELOR_PASSWORD" '{username:$username,password:$password}')" \
  | jq -r .accessToken)
curl -sS -X POST http://localhost:3001/api/v1/chat \
  -H "Content-Type: application/json" -H "X-API-Key: $AGENT_API_KEY" \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"message":"Liste mes dernières notes de frais","conversationId":"test-1"}'


# n2f-agent-ai

Agent IA pour la gestion des notes de frais Axelor (Spring Boot 3.5, Spring AI 1.1, Java 21).

| Besoin | Solution |
|---|---|
| Repondre a toute question sur les notes de frais Axelor | `ChatClient` + outils MCP Axelor (liste blanche, lecture seule par defaut) |
| Lire une photo ou un PDF et remplir les champs | `POST /api/v1/expenses/scan` : entree multimodale, sortie structuree, validation deterministe |
| RAG | pgvector + ingestion Tika ; la politique de notes de frais est consultee par un outil (`searchExpensePolicy`) |
| Multi-modeles | `agent.providers` : OpenAI, Groq, Gemini, Ollama... un bloc YAML par fournisseur, sans code |
| Memoire | `MessageChatMemoryAdvisor` + repository JDBC (conversations persistantes) |

## Architecture

```
App mobile ──X-API-Key──> Agent (Spring AI)
                           ├─ ChatClients : un client par fournisseur (endpoint compatible OpenAI)
                           ├─ AssistantService : prompt + memoire JDBC + outils MCP + PolicyTools
                           ├─ ReceiptScanService : image/PDF -> ReceiptExtraction -> ExpenseDraftValidator -> ExpenseDraft
                           └─ KnowledgeIngestionService : Tika -> TokenTextSplitter -> pgvector
                    MCP (streamable-http) ──> Axelor        PostgreSQL + pgvector
```

Principe de securite : **l'agent n'ecrit jamais dans Axelor**. Le scan renvoie un brouillon ; l'utilisateur le relit et le valide dans l'ecran de saisie de l'application.

## Demarrage

```bash
cp .env.example .env        # renseigner DB_PASSWORD, AGENT_API_KEY, une cle LLM, l'URL MCP
docker compose up -d db
mvn spring-boot:run         # en local, remplacer host.docker.internal par localhost dans AXELOR_MCP_URL
# ou : docker compose up --build
```

Au demarrage, le log liste les outils MCP decouverts et indique `[expose]` / `[masque]`.
Ajustez `AGENT_ALLOWED_TOOLS` d'apres cette liste.

## API

La connexion utilisateur vérifie les identifiants Axelor via MCP et renvoie un JWT valable cinq minutes. Le mot de
passe n'est pas conservé par l'agent. Le client doit appeler la connexion sous HTTPS, puis envoyer le JWT dans
`Authorization: Bearer ...` aux routes de chat. `X-User-Id` n'est pas une preuve d'identité.

Cette intégration couvre le chat. Le webhook Telegram n'a pas encore de moyen sûr d'obtenir un JWT Axelor par employé ;
ne l'activez pas pour les appels MCP tant que son flux d'identité distinct n'est pas intégré. Le MCP actuellement
présent n'expose que des outils de lecture : la création de lignes de frais via le scan n'est donc pas disponible.

```bash
# Connexion Axelor (installer jq pour construire le JSON sans exposer les caractères spéciaux)
TOKEN=$(curl -sS localhost:3001/api/v1/auth/login -H "X-API-Key: $K" -H "Content-Type: application/json" \
  --data "$(jq -n --arg username "$AXELOR_USERNAME" --arg password "$AXELOR_PASSWORD" '{username:$username,password:$password}')" \
  | jq -r .accessToken)

# Chat
curl -X POST localhost:3001/api/v1/chat -H "X-API-Key: $K" -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"message":"Combien de notes de frais en attente ?","provider":"groq"}'

# Flux SSE
curl -N -X POST localhost:3001/api/v1/chat/stream -H "X-API-Key: $K" -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"message":"Resume mes depenses de novembre","conversationId":"abc"}'

# Scan d'un justificatif (JPEG, PNG, WEBP ou PDF, 10 Mo max)
curl -X POST localhost:3001/api/v1/expenses/scan -H "X-API-Key: $K" -F file=@ticket.jpg

# Indexer la politique de notes de frais (cle admin)
curl -X POST localhost:3001/api/v1/knowledge/documents -H "X-API-Key: $ADMIN" -F file=@politique.pdf
```

Cote React Native (ne pas fixer le Content-Type, `fetch` ajoute la boundary) :

```ts
const form = new FormData();
form.append('file', {uri, name: 'receipt.jpg', type: 'image/jpeg'} as any);
const res = await fetch(`${AGENT_URL}/api/v1/expenses/scan`, {method: 'POST', headers: {'X-API-Key': key}, body: form});
const {draft} = await res.json(); // pre-remplir le formulaire avec draft, signaler draft.missingFields
```

# Apercu: aucune ecriture; confirmation: ecrire la ligne dans Axelor
curl -X POST localhost:3001/api/v1/expenses/scan -H "X-API-Key: $K" \
  -F file=@ticket.jpg \
  -F create=true -F confirm=false -F employeeId=12 -F expenseProductId=34

curl -X POST localhost:3001/api/v1/expenses/scan -H "X-API-Key: $K" \
  -F file=@ticket.jpg \
  -F create=true -F confirm=true -F employeeId=12 -F expenseProductId=34 \
  -F companyId=1 -F currencyId=4 -F expenseId=7
# expenseId est obligatoire pour confirm=true : la ligne est creee puis attachee a cette note

## A adapter a votre Axelor

- `agent.expense.categories` : doit correspondre aux types de frais (produits) d'Axelor.
- `agent.mcp.allowed-tools` : noms reels de vos outils MCP.
- Prompts : `src/main/resources/prompts/`.

## Points d'attention

- **Cle d'API dans l'app mobile** : elle peut etre extraite. `X-API-Key` reste une cle applicative, distincte du JWT Axelor ; ne l'embarquez pas dans une application distribuee. Exposez l'agent derriere un backend de confiance.
- **Un Axelor par deploiement** : l'URL MCP est unique. Plusieurs clients = une instance de l'agent par client (ou une resolution MCP par requete, a developper).
- **Vision** : seuls les fournisseurs `vision: true` peuvent scanner. Les photos sont reduites a 2000 px ; l'orientation EXIF n'est pas corrigee.
- **Dimensions pgvector** : changer de modele d'embedding impose de recreer la table `n2f_knowledge` (ou d'en changer le nom) et de reindexer.
- **Donnees envoyees aux LLM** : tickets et reponses MCP partent chez le fournisseur choisi. Verifiez RGPD et contrats ; Ollama permet de rester en local.
- **Memoire** : aucune purge automatique de la table de conversations ; prevoyez une retention.
- **Non fournis** : limitation de debit, authentification utilisateur, evaluation de la qualite des reponses.

## Migration vers Spring AI 2.x

Spring AI 2.x exige Spring Boot 4 et change plusieurs API (MCP, Jackson 3, etc.). Migrez apres avoir stabilise cette base, en suivant les notes de migration officielles.
