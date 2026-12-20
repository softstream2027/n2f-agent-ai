# Identite par id utilisateur Axelor (userId) de bout en bout

Principe : l'agent ne transmet au serveur MCP que `userId` (l'utilisateur Axelor), dans `_meta`. Chaque outil du MCP
traduit cet utilisateur selon son module (ici : fiche employe pour les notes de frais) et refuse tout appel sans identite.
Rien n'a ete compile ici : `mvn -q test` dans chaque projet (Java 21) avant de construire les images.

## 0. Verifier le modele de donnees (2 minutes)
L'annuaire cherche l'employe avec `Employee.user = utilisateur`. Verifiez que vos utilisateurs ont bien une fiche liee :

    read -s -p "Mot de passe: " PW; echo
    curl -s -c /tmp/ax.jar -H 'Content-Type: application/json' \
      -d "{\"username\":\"admin\",\"password\":\"$PW\"}" https://taysirflow.duckdns.org/callback -o /dev/null
    CSRF=$(awk '$6=="CSRF-TOKEN"{print $7}' /tmp/ax.jar)
    curl -s -b /tmp/ax.jar -H "X-CSRF-Token: $CSRF" -H 'Content-Type: application/json' \
      -d '{"fields":["id","name"],"limit":5,"data":{"_domain":"self.user.id = :u","_domainContext":{"u":1}}}' \
      https://taysirflow.duckdns.org/ws/rest/com.axelor.apps.hr.db.Employee/search
    rm /tmp/ax.jar; unset PW

(`u` = id utilisateur, 1 pour admin.) Une liste vide = aucun employe lie a cet utilisateur : renseignez le champ
« Utilisateur » de la fiche employe dans Axelor. Si l'appel renvoie une erreur de champ, copiez-la-moi.

## 1. Serveur MCP (n2f-mcp-expense) - a deployer EN PREMIER
Dans `mcp-server/src/` :
- nouveau : `main/.../tools/EmployeeDirectory.java`, `main/.../tools/MyExpenseTools.java`
- remplace : `main/.../tools/PrintTools.java`, `main/.../tools/ToolSupport.java`
- tests : `test/.../tools/MyExpenseToolsTest.java`, `test/.../tools/EmployeeDirectoryTest.java`
- deja fait avant : `axelor/AxelorClient.java` (action + download) et `AXELOR_EXPENSE_PRINT_ACTION` dans le .env
Nouveaux outils : `list_my_expenses`, `get_my_expense_lines`, `get_my_profile`. `print_expense` exige maintenant
l'identite. Si `org.springaicommunity.mcp.context.McpMeta` ne compile pas, copiez-moi l'erreur.

## 2. Agent (n2f-agent-ai)
Dans `agent/src/main/` :
- nouveau : `config/McpMetaConfig.java`, `telegram/ExpensePdfTools.java`
- remplace : `ai/AxelorToolCallbacks.java`, `telegram/TelegramAssistantService.java`, `telegram/TelegramBotService.java`,
  `telegram/TelegramLinkStore.java`, `telegram/TelegramAdminController.java`, `telegram/TelegramProperties.java`,
  `resources/prompts/telegram-system.txt`
- A SUPPRIMER : `telegram/EmployeeExpenseTools.java`, `telegram/ExpenseReportGateway.java`,
  `telegram/AxelorExpenseReportGateway.java`
- on garde : `telegram/McpJson.java` et son test.

Option recommandee (.env de l'agent) : cacher les nouveaux outils au chat web, qui n'envoie pas encore d'identite :
`AGENT_BLOCKED_TOOLS=list_my_*,get_my_*`

## 3. Relier Telegram a l'UTILISATEUR Axelor
Au premier demarrage, la table `telegram_link` est migree (colonne employee_id -> user_id) et ses lignes sont
supprimees (elles pointaient vers un employe, pas un utilisateur). Recreez le lien avec l'id utilisateur Axelor :

    curl -X PUT http://localhost:3001/api/v1/telegram/links \
      -H "X-API-Key: $AGENT_ADMIN_API_KEY" -H "Content-Type: application/json" \
      -d '{"telegramUserId": 9181961283, "userId": ID_UTILISATEUR_AXELOR, "label": "Test"}'

## 4. Tests a faire dans Telegram
1. « Qui suis-je ? » -> profil (userId, fiche employe liee).
2. « Mes notes de decembre », « les lignes de la note 2 », « envoie mes notes de decembre ».
3. « Montre les notes de <collegue> » ou « la note numero <id d'un autre> » -> refus.
4. Utilisateur sans fiche employe -> message « Aucune fiche employe n'est liee... ».
