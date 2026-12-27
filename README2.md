# Socle Axelor + Agent IA (Spring AI + MCP)

- `n2f-agent-ai` (3001) : échange session Axelor → JWT, chat (ChatClient + client MCP)
- `mcp-server` (3000) : serveur MCP, tool `countMyExpenses`
- `nginx.conf` : reverse proxy, agent exposé sous `/axelor-erp/agent/`

## Lancer
```bash
cp .env.example .env      # renseigner les valeurs
docker compose up --build
```
Ouvrir Axelor sur `http://localhost/axelor-erp` et se connecter.

## Tester (console du navigateur, onglet Axelor connecté)
```js
const csrf = document.cookie.split('; ').find(c => c.startsWith('CSRF-TOKEN='))?.split('=')[1];
const { access_token } = await (await fetch('/axelor-erp/agent/auth/exchange', {
  method: 'POST', credentials: 'include', headers: { 'X-CSRF-Token': csrf } })).json();

const r = await fetch('/axelor-erp/agent/api/chat', {
  method: 'POST',
  headers: { 'Authorization': 'Bearer ' + access_token, 'Content-Type': 'application/json' },
  body: JSON.stringify({ message: 'Quel est le nombre de mes notes de frais ?' }) });
console.log((await r.json()).answer);
```

## Points à valider avec votre instance Axelor
1. `GET /ws/app/info` renvoie bien `user.id` et `user.login` (`AxelorSessionService.validate`).
2. Entité `com.axelor.apps.hr.db.Expense` et domaine `self.employee.user.id = :uid` (`ExpenseTools`).
3. Si le cookie `CSRF-TOKEN` est absent (ou HttpOnly), adapter `AuthController`.
4. Si Axelor tourne à la racine (`/`), remplacer `/axelor-erp/agent/` par `/agent/` dans nginx et le JS.

## Avant la production
Redis pour les sessions (TTL = durée du JWT), réseau interne ou mTLS pour le MCP, ne jamais journaliser JSESSIONID/CSRF, tests (401 session invalide, JWT expiré, tool OK).

## Mémoire de conversation
`MessageChatMemoryAdvisor` + `MessageWindowChatMemory` (20 derniers messages, en mémoire).
La clé de mémoire est `<userId Axelor>:<conversationId>` : un utilisateur ne peut pas lire la conversation d'un autre.
`DELETE /api/chat/{conversationId}` efface une conversation. Pour la persister : `JdbcChatMemoryRepository` (PostgreSQL).

## Widget de chat
Servi par l'agent : `/axelor-erp/agent/chat-widget.js` (bulle flottante) et `/axelor-erp/agent/widget.html` (plein cadre).

Test rapide (console de l'onglet Axelor connecté, agent lancé avec `-Dspring-boot.run.profiles=local`) :
```js
document.head.appendChild(Object.assign(document.createElement('script'),
  { src: 'http://localhost:3001/axelor-erp/agent/chat-widget.js' }));
```
Intégration permanente : un menu Axelor avec une vue HTML (iframe), dans votre module :
```xml
<action-view name="action-ai-assistant" title="Assistant IA">
  <view type="html" name="http://localhost:3001/axelor-erp/agent/widget.html"/>
</action-view>
<menuitem name="menu-ai-assistant" title="Assistant IA" action="action-ai-assistant"/>
```
En production (nginx) : `name="/axelor-erp/agent/widget.html"` et `AGENT_FRAME_ANCESTORS='self'`.

## Tools MCP (lecture seule, exécutés avec la session de l'utilisateur)
| Tool | Rôle |
|---|---|
| `countMyExpenses` | nombre total de notes de frais |
| `countMyExpensesByStatus` | nombre pour un statut (DRAFT, WAITING_VALIDATION, VALIDATED, REFUSED, CANCELED) |
| `totalMyExpenses` | montant total TTC, filtre statut optionnel (max 500 notes, `truncated` si partiel) |
| `listMyRecentExpenses` | 1 à 20 dernières notes (id, statut, montant TTC, date) + nombre total |
| `getMyExpenseDetails` | notes avec leurs lignes (date, catégorie, TTC, TVA, commentaire) ; une note précise via `expenseId` |

Questions de test : « Combien de notes sont en attente de validation ? », « Quel est le montant total de mes notes validées ? »,
« Liste mes 3 dernières notes. »

Vérifier sur votre instance : `statusSelect` (1 brouillon, 2 en attente, 3 validée, 4 refusée, 5 annulée) et les champs
`inTaxTotal`, `createdOn` de `com.axelor.apps.hr.db.Expense`.

## Tests
```bash
cd mcp-server && mvn test
cd n2f-agent-ai && mvn test
```
Couverts : validation de session (valide, anonyme, 404, HTML, expirée), échange CSRF/JWT (le JSESSIONID n'est jamais dans le jeton),
filtre de clé interne du MCP, requêtes Axelor (cookies, filtre utilisateur, filtre statut, erreurs sans fuite), limitation de débit.

## Durcissement
Limite de 20 requêtes/min/utilisateur (`AGENT_RATE_LIMIT`), erreurs LLM/MCP renvoyées en 502 sans détail.
Reste à faire avec l'infra : sessions dans Redis, mémoire persistée en PostgreSQL.

## Scan de justificatifs
Dans le widget, 📎 → photo du ticket → le modèle vision extrait fournisseur, date, TTC, TVA, devise, catégorie →
l'utilisateur relit/corrige → « Créer le brouillon ».

```
widget ──photo──▶ agent /api/receipts/scan ──▶ modèle vision (sans outils)      [rien écrit]
widget ◀─formulaire pré-rempli──┘
widget ──confirmation──▶ agent /api/receipts/{id}/confirm ──▶ mcp-server /internal/expenses/draft ──▶ Axelor
```
Sécurité : l'écriture n'est PAS un tool MCP (le LLM ne peut pas écrire) ; contenu de l'image traité comme non fiable ;
type d'image vérifié par signature ; 5 scans en attente max par utilisateur, 15 min ; la photo est réduite côté navigateur
(EXIF/GPS supprimés).

**Confidentialité** : l'image est envoyée au fournisseur du modèle vision (Groq par défaut). Vérifiez son contrat de traitement
des données avant usage réel (tickets = noms, fragments de carte...).

### Écriture dans Axelor (activée par défaut ; mode test disponible)
1. `EXPENSE_WRITE_ENABLED=false` (mode test, utile pour déboguer) : « Créer le brouillon » prépare la requête sans l'envoyer. Les lectures
   (employé, société, catégories) sont réelles : elles valident déjà votre modèle de données.
2. Créez à la main une note de frais avec 1 ligne dans Axelor, ouvrez F12 → Réseau, et comparez les corps des requêtes
   `POST /ws/rest/com.axelor.apps.hr.db.Expense` et `…ExpenseLine` avec `ExpenseDraftService.expense()/line()`. Ajustez les champs, puis
   laissez `EXPENSE_WRITE_ENABLED=true` (valeur par défaut). En cas de refus, le détail d'Axelor est dans le log du `mcp-server` (jamais côté client).

### Modèles vision (principal + secours)
`AGENT_VISION_PROVIDER` (groq | gemini) est essayé en premier ; en cas d'erreur ou de réponse illisible, `AGENT_VISION_FALLBACK`
prend le relais (défaut : gemini, ignoré si `GEMINI_API_KEY` est vide). Le log indique quel fournisseur a lu le justificatif.
Lister les modèles accessibles à vos clés :
```bash
curl -s https://api.groq.com/openai/v1/models -H "Authorization: Bearer $GROQ_API_KEY" | grep -o '"id": *"[^"]*"'
curl -s https://generativelanguage.googleapis.com/v1beta/openai/models -H "Authorization: Bearer $GEMINI_API_KEY" | grep -o '"id": *"[^"]*"'
```
Les variables `EMBEDDING_*` ne servent pas encore : elles seront utilisées par le RAG.

### Ligne imbriquée dans `generalExpenseLineList`
La note est créée en une seule requête, la ligne étant imbriquée dans la liste utilisée par le formulaire Axelor
(`expense.lines-field`, variable `EXPENSE_LINES_FIELD`, défaut `generalExpenseLineList`) : Axelor renseigne lui-même la relation
inverse. Comme Axelor ignore sans erreur un champ inconnu, l'agent vérifie ensuite que la ligne est rattachée
(`size(self.<champ>) > 0`) ; sinon la note vide est supprimée (`removeAll`) ou signalée à l'utilisateur.
Les totaux de la note (calculés par la logique métier d'Axelor à l'enregistrement dans l'interface) peuvent rester à 0 tant que
la note n'a pas été ouverte et enregistrée dans Axelor.

### Société active, devise, période, statut
- **Lecture** : toutes les requêtes (tools) sont limitées aux notes de l'employé ET de la **société active** de l'utilisateur
  (`User.activeCompany`, relue à chaque appel). Une note d'une autre société n'est jamais retournée.
- **Création** : `company` et `currency` (devise de la société) sont renseignés ; `period` = période de la société qui contient la
  date du jour (`Period.year.company`, option `EXPENSE_PERIOD_YEAR_TYPE` pour imposer le type d'année) ; si aucune période n'est
  trouvée, la note est créée quand même et le message le signale.
- **Statut initial** : `EXPENSE_INITIAL_STATUS=2` (en attente de validation) ; `1` pour revenir au brouillon.
- **`typeSelect`** : `EXPENSE_TYPE_SELECT` (vide = non envoyé).
Création par API REST : la logique du bouton « Envoyer » d'Axelor (numéro de séquence, notifications, date d'envoi...) n'est pas
exécutée ; vérifiez dans Axelor que la note créée est cohérente.

## Production : agent sous le même domaine qu'Axelor (Caddy)
Le cookie `JSESSIONID` (HttpOnly) n'est envoyé qu'à **son hôte exact** : un agent sur un autre sous-domaine
(`agent-ai.exemple.org` vs `axelor.exemple.org`) ne le reçoit jamais, et l'échange session → JWT échoue
(« Session Axelor introuvable »). Les suffixes publics comme `duckdns.org` empêchent aussi de partager un cookie entre sous-domaines.
Solution : servir l'agent **sous le domaine d'Axelor**, dans le bloc Caddy d'Axelor, avant le `handle` par défaut :

```caddy
{$AXELOR_DOMAIN} {
	tls { protocols tls1.2 tls1.3 }
	import common
	request_body { max_size 20MB }

	# Agent IA : même origine qu'Axelor (cookie de session, pas de CORS)
	handle_path /agent/* {
		reverse_proxy n2f-agent-ai:3001 {
			transport http { read_timeout 300s }
		}
	}

	handle {
		reverse_proxy app:8080 {
			transport http { read_timeout 1800s write_timeout 1800s }
		}
	}
}
```
Le widget se charge alors depuis `https://<domaine-axelor>/agent/chat-widget.js` (ou `/agent/widget.html` en iframe).
Côté conteneurs : `AXELOR_BASE_URL=http://app:8080` pour l'agent et le MCP (réseau interne, sans `/axelor-erp`).
Pas de CORS à configurer (`AGENT_CORS_ORIGINS` vide). Le sous-domaine `agent-ai...` peut rester pour d'autres usages (Telegram, mobile),
mais pas pour l'échange de session du widget.

### Production : « Invalid CORS request » (403) sur /auth/exchange
Tout POST du navigateur porte un en-tête `Origin`, même vers sa propre origine. Derrière Caddy (TLS terminé au proxy), Spring voit
du `http` et juge la requête cross-origin ; sans origine autorisée il répond 403. Deux réglages sur le conteneur de l'agent :
```yaml
AGENT_CORS_ORIGINS: https://${AXELOR_DOMAIN}           # autorise explicitement l'origine d'Axelor
SERVER_FORWARD_HEADERS_STRATEGY: native                # lit X-Forwarded-Proto/Host envoyés par Caddy
```

### Le scan échoue sur Chrome mais pas sur Firefox
1. DevTools (F12) > Réseau > clic droit sur l'en-tête > cocher **Protocole** ; regarder `/agent/api/receipts/scan` :
   `h3` + statut `(failed)` / `ERR_QUIC_PROTOCOL_ERROR` = HTTP/3 (QUIC) mal supporté par le chemin UDP de votre serveur
   (les petits POST du chat passent, les envois plus lourds non). Vérifier `docker logs n2f-caddy | grep -i buffer`, et tester
   en désactivant HTTP/3 dans Caddy :
   ```caddy
   {
   	email {$ACME_EMAIL}
   	servers {
   		protocols h1 h2
   	}
   }
   ```
   (et retirer `"443:443/udp"` du service caddy). Alternative : `sysctl -w net.core.rmem_max=7500000 net.core.wmem_max=7500000`.
2. Test en fenêtre privée (extensions désactivées) et rechargement forcé (Ctrl+Maj+R) pour écarter une extension ou un JS en cache.
3. Le widget journalise `[n2f-widget] ...` dans la console en cas d'échec de décodage ou d'envoi.

### Surcharge d'un fournisseur (503 « This model is currently experiencing high demand »)
Erreur transitoire côté fournisseur (Gemini, Groq...). Spring AI réessaie par défaut 10 fois avec des attentes jusqu'à 3 minutes :
la requête dépasse alors le délai du proxy et le navigateur voit une connexion interrompue. Réglage retenu : 2 essais, attente 1 s puis 2 s,
délai de lecture 45 s (`AI_RETRY_MAX_ATTEMPTS`, `AI_READ_TIMEOUT`), puis bascule sur le fournisseur de secours ; si tous échouent,
le formulaire s'affiche vide avec « Lecture automatique impossible » pour une saisie manuelle. Le log indique la cause :
`docker logs n2f-agent-ai 2>&1 | grep -E "Vision (groq|gemini)"`.
Variables sans reconstruction d'image : `SPRING_AI_RETRY_MAX_ATTEMPTS`, `SPRING_AI_RETRY_BACKOFF_INITIAL_INTERVAL`,
`SPRING_AI_RETRY_BACKOFF_MULTIPLIER`, `SPRING_AI_RETRY_BACKOFF_MAX_INTERVAL`, `SPRING_HTTP_CLIENT_READ_TIMEOUT`.

## Suivi des fournisseurs LLM (surcharge, quota, tokens)
`LlmMonitor` journalise chaque appel chat et vision. Exemples de lignes :
```
LLM groq/openai/gpt-oss-20b OK : tokens entrée 1245, sortie 87 | quota groq : requêtes restantes 14388/14400 (reset 6s), tokens restants 5900/6000 | aujourd'hui : 12 appel(s), 12 OK, 0 échec(s), tokens 15840 (entrée 14900 / sortie 940)
LLM gemini/gemini-3.5-flash WARN ÉCHEC [OVERLOAD] HTTP 503 : This model is currently experiencing high demand... | aujourd'hui : 3 appel(s), 1 OK, 2 échec(s) {OVERLOAD=2}, tokens 1820 (...)
LLM groq/qwen/qwen3.8-27b WARN ÉCHEC [QUOTA_EXHAUSTED] HTTP 429 : tokens par jour (TPD) : limite 100000, utilisés 99912, demandés 4563 — réessayer dans 4m30s
Bilan LLM groq/openai/gpt-oss-20b : 42 appel(s), 40 OK, 2 échec(s) {RATE_LIMIT=2}, tokens 51230 (entrée 49000 / sortie 2230)
```
Catégories : `OVERLOAD` (503, « forte demande »), `RATE_LIMIT` (limite par minute, temporaire), `QUOTA_EXHAUSTED` (limite par jour atteinte),
`AUTH` (clé), `MODEL_NOT_FOUND`, `BAD_REQUEST`, `SERVER_ERROR`, `TIMEOUT`, `UNPARSABLE` (réponse non JSON), `OTHER`.
- **Groq** : le quota restant vient de ses en-têtes `x-ratelimit-*` (lus à chaque réponse) ; en cas de 429, le message donne limite, utilisé, demandé.
- **Gemini** : pas de quota restant dans les réponses ; on journalise les tokens que NOTRE application a consommés et le détail des erreurs
  (`quotaId`, `retryDelay`). Le quota officiel se consulte dans Google AI Studio.
- Compteurs en mémoire par fournisseur/modèle, remis à zéro à minuit (heure du serveur) et au redémarrage. Bilan périodique : `LLM_SUMMARY_INTERVAL` (défaut 30 min) ;
  `LLM_LOG_SUCCESS=false` pour ne garder que les échecs et les bilans.
- Aucune clé ni contenu de justificatif dans ces logs ; les identifiants d'organisation/projet sont masqués.
Consulter : `docker logs n2f-agent-ai 2>&1 | grep -E "LLM |Bilan LLM"`.

## Canaux : navigateur, application mobile, Telegram
Même agent, mêmes outils, mêmes droits : dans les trois cas l'agent agit avec **la session Axelor de l'utilisateur** (jamais un
compte technique), donc Axelor applique ses propres permissions.

| Canal | Comment l'utilisateur est identifié |
|---|---|
| Navigateur (widget) | Cookies Axelor -> `POST /auth/exchange` (même domaine : `/agent`) |
| Application mobile | Session Axelor déjà ouverte par l'app -> `POST /auth/exchange` ; ou identifiants -> `POST /auth/login` |
| Telegram | Liaison unique par code (ci-dessous) ; **aucun mot de passe saisi dans Telegram** |

### Application mobile
Deux entrées possibles, au choix, qui renvoient le même jeton :
```bash
# A. L'app a déjà une session Axelor (cas de aos-mobile-core) : cookie + jeton CSRF, comme AgentScanService.ts
curl -s -X POST https://AXELOR/agent/auth/exchange -H "X-CSRF-Token: $CSRF" \
     -H "Cookie: JSESSIONID=$SID; CSRF-TOKEN=$CSRF"

# B. L'app n'a que les identifiants : l'agent ouvre lui-même la session Axelor (mot de passe ni conservé ni journalisé)
curl -s -X POST https://AXELOR/agent/auth/login -H 'Content-Type: application/json' \
     -d '{"username":"jdoe","password":"..."}'
# -> {"access_token":"...","token_type":"Bearer","expires_in":1800}

TOKEN=...
curl -s https://AXELOR/agent/api/chat -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
     -d '{"message":"Combien de notes ?","conversationId":"mobile-1"}'
curl -s https://AXELOR/agent/api/receipts/scan -H "Authorization: Bearer $TOKEN" -F file=@ticket.jpg
curl -s -X POST https://AXELOR/agent/api/receipts/$SCAN_ID/confirm -H "Authorization: Bearer $TOKEN" \
     -H 'Content-Type: application/json' -d '{"date":"2026-12-19","totalInclTax":93.85,"taxAmount":15.64,"productId":12}'
```
- Jeton valable 30 min ; sur `401`, refaire l'échange ou la connexion (la session Axelor expire après 60 min d'inactivité).
- `/auth/login` : 5 tentatives / 10 min par couple (adresse IP, identifiant), 30 par adresse IP ; 20 requêtes/min par utilisateur ensuite.
- Photos : JPEG, PNG ou WebP, 4 Mo maximum (réduire à ~1600 px côté app). Pas de PDF.
- Un client natif n'a pas de CORS : le sous-domaine de l'agent et `https://AXELOR/agent` fonctionnent tous deux.

### Telegram
1. **Créer le bot** : dans Telegram, @BotFather > `/newbot` > noter le **jeton** et le **nom d'utilisateur** du bot.
2. **Variables** de l'agent (le secret : `openssl rand -hex 32`) :
```yaml
TELEGRAM_ENABLED: "true"
TELEGRAM_BOT_TOKEN: "<jeton BotFather>"            # secret : jamais dans un dépôt ni un log
TELEGRAM_BOT_USERNAME: "mon_bot"
TELEGRAM_WEBHOOK_SECRET: "<64 caractères hexadécimaux>"
TELEGRAM_WEBHOOK_URL: "https://AXELOR/agent/telegram/webhook"
```
3. **Caddy** : rien à ajouter, `/agent/*` est déjà routé vers l'agent. Au démarrage, l'agent déclare lui-même le webhook (log
   « Webhook Telegram enregistré »). Telegram exige du HTTPS valide (Let's Encrypt convient).
4. **Relier un compte** : dans le widget Axelor, bouton **✈** > ouvrir le lien (ou envoyer `/start CODE` au bot). Le code est à usage
   unique et valable 10 min. Ensuite : questions en texte, ou **photo d'un justificatif** : le bot affiche fournisseur, date, TTC, TVA et
   catégorie ; **rien n'est créé avant le bouton « ✅ Créer la note »**.
5. Commandes : `/aide`, `/nouveau` (nouvelle conversation), `/deconnexion` (délier ce compte).

Modèle de sécurité :
- Webhook public mais protégé par `X-Telegram-Bot-Api-Secret-Token` (comparaison à temps constant) ; mises à jour dédoublonnées.
- Seuls les **chats privés liés** sont servis ; groupes et canaux ignorés ; 15 messages/min par chat.
- La session liée est gardée ouverte par un appel périodique (15 min) ; la liaison dure au plus `TELEGRAM_LINK_MAX_HOURS` (24 h par défaut),
  puis il faut relier. En mémoire : un redémarrage de l'agent ou d'Axelor oblige à relier (le bot l'indique).
- Qui contrôle le compte Telegram lié agit avec les droits de l'utilisateur tant que la liaison dure : `/deconnexion` la supprime.
- Les photos transitent par les serveurs de Telegram (les discussions avec un bot ne sont pas chiffrées de bout en bout) :
  éviter les documents sensibles. Le jeton du bot est dans l'URL des appels : l'agent ne journalise jamais de message d'exception Telegram.

Diagnostic : `docker logs n2f-agent-ai 2>&1 | grep -i telegram` ; état du webhook : `getWebhookInfo` de l'API Bot (ne jamais coller le jeton dans un chat ou un ticket).
