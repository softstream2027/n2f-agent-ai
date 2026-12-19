# Envoi des PDF de notes de frais par Telegram

Deux projets sont touches : le serveur MCP (n2f-mcp-expense) et l'agent (n2f-agent-ai). Rien n'a ete compile ici
(pas de JDK) : lancez `mvn -q test` dans chaque projet avant de construire les images.

## 1. Trouver l'action d'impression d'Axelor (obligatoire, je ne peux pas la deviner)
1. Dans Axelor, ouvrez une note de frais.
2. Firefox : F12 > onglet « Reseau » (Network).
3. Cliquez sur le bouton **Imprimer** de la note.
4. Cherchez la requete `POST .../ws/action` : dans l'onglet « Requete », le champ `"action"` donne le nom (ex. `action-xxx-print`).
5. Dans l'onglet « Reponse » de cette meme requete, copiez le JSON (il contient le lien du PDF). Envoyez-moi les deux
   (action + reponse) si le test du point 4 ci-dessous echoue.

## 2. Serveur MCP
- Copier `mcp-server/src/...` dans le projet : `tools/PrintTools.java` (nouveau) et `axelor/AxelorClient.java` (remplace l'existant :
  ajout de `action(...)`, `download(...)`).
- Ajouter dans le `.env` du serveur MCP : `AXELOR_EXPENSE_PRINT_ACTION=<nom trouve a l'etape 1>`
- Reconstruire et redeployer l'image n2f-mcp-expense.
- L'outil `print_expense` n'est pas expose au modele (le filtre `search_*,get_*,list_*,count_*` ne le laisse pas passer).

## 3. Agent
- Copier `agent/src/...` : `telegram/AxelorExpenseReportGateway.java`, `telegram/McpJson.java`, le test `McpJsonTest.java`,
  `ai/AxelorToolCallbacks.java` (remplace l'existant : 2 noms ajoutes a la liste blanche des appels internes),
  `prompts/telegram-system.txt` (section Erreurs corrigee).
- Reconstruire et redeployer l'image n2f-agent-ai.

## 4. Verifier
Dans Telegram (employe 19, qui doit avoir au moins une note avec une ligne dans la periode) :
1. « Montre mes notes de decembre » -> liste id / reference / date / statut / montant.
2. « Envoie mes notes de decembre » -> un PDF par note.
Si le PDF echoue : `docker compose logs --tail 80 n2f-mcp-server | grep print_expense` (le log affiche le debut de la reponse Axelor).
