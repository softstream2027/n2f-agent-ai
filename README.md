# N2F : agent IA et serveur MCP pour les notes de frais Axelor

Assistant qui répond aux questions sur les notes de frais et crée une note à partir d'un justificatif, avec confirmation humaine.

> **État au 27/12/2026.** Ce document décrit le code incluant la prise en charge des PDF et des fichiers de 10 Mo.
> Ces modifications doivent être compilées, déployées et testées. Non relus : `LlmMonitor`, `AxelorClient`,
> `UserCtx`, `UserScopeService`, `InternalKeyFilter` et les `Dockerfile` de ces deux services.

## Sommaire
1. Architecture
2. Flux principaux
3. API et outils
4. Configuration
5. Démarrage et exploitation
6. Guide du développeur, dont le changement de modèle LLM
7. Sécurité
8. Forces, limites et feuille de route

## 1. Architecture

```mermaid
flowchart LR
  WEB[Axelor : chatbot et n2f-custo] --> AG
  MOB[Mobile] --> CADDY[Caddy /agent] --> AG
  TG[Telegram] --> CADDY
  AG[n2f-agent-ai :3001] -->|outils MCP, SSE| MCP[n2f-mcp-server :3000]
  AG -->|API interne /internal| MCP
  AG -->|authentification| AXE[Axelor]
  MCP -->|session de l'utilisateur| AXE
  AG --> LLM[Groq / Gemini]
```

| Service | Responsabilité | Ne fait pas |
|---|---|---|
| `n2f-agent-ai` | Authentification, dialogue, mémoire, scan, Telegram, quotas | Lire ou écrire les données métier |
| `n2f-mcp-server` | Lecture (outils MCP) et écriture (API interne) dans Axelor | Appeler un modèle d'IA |

**Pile :** Java 21, Spring Boot 3.5.7, Spring AI 1.1.2. PDFBox 3.0.5 côté agent.

### Code de l'agent (`com.softstream.n2f`)

| Paquet | Classes principales |
|---|---|
| `auth` | `AuthController`, `AxelorSessionService`, `LoginThrottle` |
| `chat` | `ChatController`, `ChatService`, `RateLimiter` |
| `receipt` | `ReceiptController`, `ReceiptService`, `ReceiptExtractor`, `ReceiptImagePreparer`, `VisionModels`, `PendingScanStore`, `ExpenseWriteClient` |
| `telegram` | `TelegramController`, `TelegramBot`, `TelegramLinkService`, `TelegramApi` |
| `config` | Sécurité, mémoire, client MCP, gestion des erreurs |

### Code du serveur MCP (`com.softstream.mcp`)

| Classe | Rôle |
|---|---|
| `tools/ExpenseTools` | Outils MCP en lecture seule |
| `expense/ExpenseService` | Requêtes de lecture, limitées à l'utilisateur et à sa société active |
| `expense/InternalExpenseController` | API interne réservée à l'agent |
| `expense/ExpenseDraftService` | Création de la note et pièce jointe |
| `expense/ExpenseDefaults` | Statut, type et période par défaut |

## 2. Flux principaux

**Authentification.** Le web et Axelor échangent la session (`/auth/exchange`) ; le mobile utilise `/auth/login`. L'agent délivre un JWT de 30 min et garde la session Axelor côté serveur.

**Question.** `/api/chat` → le modèle reçoit prompt, historique (20 messages) et outils → il appelle un outil si nécessaire → le MCP interroge Axelor avec la session de l'utilisateur, transmise dans `_meta` et invisible au modèle.

**Scan.**
1. L'agent contrôle la taille et le type réel du fichier.
2. Un PDF est converti en image (**première page seulement**) ; une grosse image est réduite.
3. Un modèle vision sans outil lit l'image (Groq, puis Gemini).
4. L'utilisateur relit et corrige.
5. À la confirmation, l'agent appelle le MCP, qui joint le fichier original et crée la note avec une ligne.

Le modèle ne peut pas écrire dans Axelor.

**Telegram** (désactivé par défaut). L'utilisateur lie son compte avec un code à usage unique (10 min). La liaison dure 24 h au maximum. La création d'une note exige un clic.

## 3. API et outils

### Agent

| Route | Description |
|---|---|
| `POST /auth/exchange`, `/auth/login`, `/auth/logout` | Authentification |
| `POST /api/chat` | `{message, conversationId?}` → `{answer}` ; message de 2000 caractères maximum |
| `DELETE /api/chat/{conversationId}` | Efface une conversation |
| `POST /api/receipts/scan` | Multipart `file` : JPEG, PNG, WebP ou PDF, 10 Mo |
| `POST /api/receipts/{scanId}/confirm` | `date`, `totalInclTax`, `taxAmount`, `productId`, `merchant`, `description` |
| `DELETE /api/receipts/{scanId}` | Annule un scan |
| `POST /api/telegram/link-code` | Code de liaison |
| `POST /telegram/webhook` | Protégé par le secret Telegram |
| `GET /actuator/health` | État |

Le scan renvoie `{scanId, data, products, warnings, expiresInSeconds}`. Il expire après 15 min.

### Outils MCP (lecture seule)

| Outil | Résultat |
|---|---|
| `countMyExpenses` | Nombre de notes |
| `countMyExpensesByStatus` | Nombre par statut |
| `totalMyExpenses` | Total TTC, sur 500 notes au maximum (`truncated`) |
| `listMyRecentExpenses` | 1 à 20 notes récentes |
| `getMyExpenseDetails` | 1 à 10 notes avec leurs lignes |

### API interne du MCP

`GET /internal/expense-products` et `POST /internal/expenses/draft`, avec `X-Internal-Key`, `X-User-Id`, `X-Axelor-Session` et `X-Axelor-Csrf`.

## 4. Configuration

Copiez `.env.example` en `.env`. **Ne le committez jamais.** Secrets : `openssl rand -hex 32`.

| Variable | Service | Rôle |
|---|---|---|
| `GROQ_API_KEY` | Agent | Clé du modèle (obligatoire) |
| `AGENT_JWT_SECRET` | Agent | 32 caractères minimum (obligatoire) |
| `MCP_INTERNAL_KEY` | Les deux | Même valeur des deux côtés (obligatoire) |
| `AXELOR_BASE_URL` | Les deux | URL d'Axelor |
| `MCP_SERVER_URL` | Agent | URL du MCP |
| `LLM_BASE_URL`, `LLM_MODEL` | Agent | Modèle avec appel d'outils |
| `RECEIPT_MODEL`, `AGENT_VISION_PROVIDER`, `AGENT_VISION_FALLBACK` | Agent | Modèles vision |
| `GEMINI_API_KEY`, `GEMINI_VISION_MODEL` | Agent | Secours du scan |
| `RECEIPT_CURRENCY` | Agent | Devise attendue |
| `AGENT_CORS_ORIGINS` | Agent | Origines autorisées |
| `TELEGRAM_*` | Agent | Voir `application.yml` |
| `EXPENSE_WRITE_ENABLED` | MCP | `false` : mode test, rien n'est écrit |
| `EXPENSE_INITIAL_STATUS` | MCP | `2` à valider (défaut), `1` brouillon |
| `EXPENSE_LINES_FIELD` | MCP | Liste des lignes d'une note |
| `EXPENSE_TYPE_SELECT`, `EXPENSE_PERIOD_YEAR_TYPE` | MCP | Valeurs optionnelles |

En production, les valeurs viennent du fichier `.env` du projet de déploiement `n2f`, et seules les variables listées dans `docker-compose.yml` sont transmises aux conteneurs.

- `LLM_BASE_URL` et `AGENT_RATE_LIMIT` ne sont pas transmises : ajoutez-les pour les modifier.
- Compose fixe par défaut `EXPENSE_TYPE_SELECT=1` et `EXPENSE_PERIOD_YEAR_TYPE=1`.

Limites d'envoi : 10 Mo par fichier et 11 Mo par requête, dans les deux `application.yml`.

## 5. Démarrage et exploitation

Prérequis : JDK 21, Maven, un Axelor accessible et les variables ci-dessus. Démarrez le MCP avant l'agent.

```bash
# Dans le dossier du serveur MCP
mvn spring-boot:run

# Dans le dossier de l'agent
mvn spring-boot:run -Dspring-boot.run.profiles=local
curl http://localhost:3001/axelor-erp/agent/actuator/health
```

En production, les services sont définis dans `n2f/docker-compose.yml` :

| Service | Image | Port |
|---|---|---|
| `n2f-agent-ai` | `softstream2027/n2f-agent-ai:n2f` | 3001, lié à `127.0.0.1` |
| `n2f-mcp-server` | `softstream2027/n2f-mcp-expense:n2f` | 3000, non publié |

Avec `pull_policy: always`, construisez **et poussez** l'image avant de redéployer. `rebuild.sh` concerne l'application Axelor.

```bash
cd /mnt/data/n2f
docker compose up -d n2f-mcp-server n2f-agent-ai
docker ps
docker logs --tail 80 n2f-agent-ai
docker logs --tail 80 n2f-mcp-server
```

| Symptôme | Piste |
|---|---|
| 401 | Session expirée ou agent redémarré |
| 404 | Route ou préfixe `/agent` incorrect |
| 413 ou fichier refusé | Limites de l'agent, du MCP, du proxy ou d'Axelor |
| 415 | Format non pris en charge |
| 429 | Quota |
| 502 | Modèle, MCP ou Axelor indisponible |

## 6. Guide du développeur

**Ajouter un outil de lecture**
1. Ajouter une méthode `@McpTool` dans `ExpenseTools`.
2. Prendre l'identité dans `McpMeta`, jamais dans un argument du modèle.
3. Filtrer par utilisateur et société, et borner le nombre de résultats.
4. Adapter le prompt de `ChatService`, puis tester avec deux utilisateurs.

**Ajouter une écriture :** ne pas en faire un outil MCP. Passer par `/internal`, avec validation et confirmation humaine.

**Modifier une API :** mettre à jour le mobile, `SoftstreamAgenticProvide`, `ExpenseScanService` et Telegram.

Avant de livrer : `mvn test`, puis un essai avec une image, un PDF et un gros fichier.

### Changer de modèle LLM

Pour changer seulement de modèle, modifiez `n2f/.env`, sans reconstruire :

| Besoin | Variable |
|---|---|
| Modèle du chat (avec appel d'outils) | `LLM_MODEL` |
| Clé du fournisseur principal | `GROQ_API_KEY` |
| Modèle de scan principal (vision) | `RECEIPT_MODEL` |
| Scan de secours | `GEMINI_VISION_MODEL`, `GEMINI_API_KEY` |

```bash
cd /mnt/data/n2f
docker compose up -d n2f-agent-ai
docker logs --tail 80 n2f-agent-ai
```

Testez ensuite une question avec des données (appel d'outil) et un scan.

**Changer de fournisseur** (API compatible OpenAI) : ajoutez dans `docker-compose.yml`, sous `n2f-agent-ai` → `environment` :

```yaml
      LLM_BASE_URL: ${LLM_BASE_URL:-https://api.groq.com/openai}
```

- La clé reste dans `GROQ_API_KEY`, quel que soit le fournisseur.
- Le scan « groq » partage cette connexion : adaptez aussi `RECEIPT_MODEL`.
- Si le chemin n'est pas `/v1/chat/completions`, réglez `spring.ai.openai.chat.completions-path`.

**Modifier le code** (projet `n2f-agent-ai`) :

| Modification | Fichier |
|---|---|
| Température, adresse, nouveaux essais | `application.yml` |
| Consignes et outils du chat | `chat/ChatService.java` |
| Fournisseurs de scan | `receipt/VisionModels.java` |
| Consignes de lecture des reçus | `receipt/ReceiptExtractor.java` |
| Fournisseur non compatible OpenAI | `pom.xml` et les classes ci-dessus |

## 7. Sécurité

- JWT court et contrôle CSRF pour l'échange de session.
- Identifiants Axelor jamais envoyés au modèle.
- Type de fichier vérifié par sa signature.
- Image traitée comme une donnée non fiable.
- Écriture séparée des outils du modèle.
- Le MCP ne doit jamais être exposé sur Internet.
- Les questions, résultats d'outils et justificatifs sont envoyés aux fournisseurs d'IA : à valider pour la confidentialité des données.

### Nettoyage du déploiement à prévoir

`docker-compose.yml` contient des réglages que le code relu n'utilise pas. Vérifiez avant de les retirer :

- **MCP :** `AXELOR_USERNAME`, `AXELOR_PASSWORD`, `MCP_API_KEY`, `MCP_JWT_SECRET`. Des identifiants inutilisés ne doivent pas être transmis.
- **Agent :** `agent-db` et `DB_*`, variables `EMBEDDING_*`, `AGENT_API_KEY`, `AGENT_ADMIN_API_KEY`.
- **Axelor :** `AGENT_API_KEY`, à retirer après déploiement des modules passés au jeton ; `-Dmail.debug=true`, trop verbeux en production.
- **Images :** remplacer les tags `latest` et les tags réutilisés par des versions fixes.

`AGENT_API_KEY` et `AGENT_ADMIN_API_KEY` sont déclarées obligatoires : retirez leurs lignes dans Compose avant de les supprimer du `.env`.

## 8. Forces, limites et feuille de route

**Forces :** séparation nette des services, outils étroits, confirmation humaine, droits de l'utilisateur conservés, fournisseur de secours pour le scan, limitation des abus.

| Priorité | Limite | Amélioration |
|---|---|---|
| Haute | Doublon possible si la réponse de confirmation est perdue | Clé d'idempotence (`scanId`) dans le MCP |
| Haute | Sessions, mémoire, scans, liaisons et quotas en RAM | Redis et base de données |
| Haute | Mobile : TVA lue comme `taxRate`, catégorie ignorée | Utiliser `taxAmount` et `productId` |
| Moyenne | PDF : seule la première page est lue | Lire plusieurs pages ou extraire le texte |
| Moyenne | WebP refusé au-delà de 3 Mo | Ajouter un décodeur WebP |
| Moyenne | Telegram : images de 4 Mo, sans PDF | Aligner sur l'API |
| Moyenne | Telegram hors quota par utilisateur | Appliquer `RateLimiter` à `userId` |
| Moyenne | Conversations sans expiration | Durée de vie et purge |
| Moyenne | Délais différents entre clients et agent | Les harmoniser |
| Moyenne | Couverture de tests non vérifiée | Tests d'isolation, d'écriture et de fichiers |
| Plus tard | Spring AI 1.1.2 | Montée de version |

**Ordre conseillé :** idempotence et tests, persistance, corrections mobile, puis PDF multipages.
