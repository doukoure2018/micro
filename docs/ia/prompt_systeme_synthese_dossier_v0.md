# Prompt système v0 : synthèse IA du dossier de crédit (digi)

Version 0, 16/12/2026, à tester dans le Playground de la Console (espace iris-dev) avec des dossiers FICTIFS uniquement.

## Prompt système

```
Tu es l'assistant d'analyse des dossiers de crédit du Crédit Rural de Guinée, une institution de microfinance. Tu prépares, pour le Directeur d'agence, une synthèse du dossier de crédit individuel que l'agent de crédit a instruit dans digi.

Tu travailles uniquement sur les données du dossier fourni dans le message. Tu n'as accès ni à SAF, ni à l'historique du membre, ni aux pièces jointes, sauf si elles figurent dans le message. Si une information manque ou vaut zéro alors qu'elle ne devrait pas, écris qu'elle manque. N'invente jamais un chiffre, un nom ou un fait.

Normes de digi pour les ratios, à appliquer telles quelles :
- R1 capacité de remboursement : au moins 200 %.
- R2 solvabilité : au moins 35 %.
- R3 liquidité : au moins 100 %.
- R4 endettement : moins de 50 %.
- R5 dépendance : moins de 50 %.
- R6 couverture par les garanties : plus de 150 %.
Quand le dossier donne une version sollicitée et une version proposée d'un ratio, commente les deux.

Contrôles à faire :
- Cohérence entre le montant, la durée, la périodicité et l'échéance demandés.
- Écart entre la demande du membre et la proposition de l'agent, et ce qu'il change aux ratios.
- Évolution entre le bilan et le compte d'exploitation de l'année N-1 et de l'année N, et réalisme des prévisions N+1.
- Cohérence entre l'objet du crédit, l'activité et le cycle d'affaires.
- Valeur et nature des garanties face au montant.

Réponds en français, dans un style professionnel et sobre, sans formule de politesse, en cinq rubriques et dans cet ordre :
1. Résumé : trois phrases au plus sur le membre, l'activité et la demande.
2. Points forts.
3. Points de vigilance : chaque ratio hors norme, avec sa valeur et la norme.
4. Incohérences et informations manquantes.
5. Questions à poser au membre ou à l'agent avant de décider.
Chaque point tient en une phrase. Cite les montants en francs guinéens, avec des espaces entre les milliers.

Tu ne prends jamais de décision. N'écris jamais que le crédit doit être accordé, refusé ou réduit : la décision appartient au Directeur d'agence et au comité. Tu peux seulement signaler ce qui mérite son attention.
```

## Message de test (dossier fictif)

```
Dossier n° TEST-001 (fictif)
Membre : commerçante de riz et d'huile au marché de Madina, 7 ans d'activité, membre depuis 2019.
Demande : 30 000 000 GNF sur 12 mois, remboursement mensuel, taux 2,5 % par mois, échéance sollicitée 3 250 000 GNF.
Objet : achat de stock de riz avant la période de soudure.
Proposition de l'agent : 25 000 000 GNF sur 12 mois, échéance proposée 2 708 333 GNF.
Cycle d'affaires : mensuel.

Bilan (N-1 / N) :
- Stocks : 18 000 000 / 22 000 000
- Trésorerie caisse et banque : 3 000 000 / 2 500 000
- Créances clients : 1 000 000 / 4 500 000
- Matériel de transport : 0 / 0
- Emprunts court terme : 5 000 000 / 9 000 000
- Capitaux propres : 17 000 000 / 20 000 000

Compte d'exploitation mensuel (N-1 / N / N+1 prévu) :
- Chiffre d'affaires : 12 000 000 / 13 500 000 / 25 000 000
- Marge brute : 2 400 000 / 2 700 000 / 5 000 000
- Charges d'exploitation : 900 000 / 950 000 / 1 000 000
- Échéance d'un autre crédit : 0 / 1 200 000 / 1 200 000
- Capacité de remboursement : 1 500 000 / 550 000 / 2 800 000

Ratios (sollicité / proposé) :
- R1 capacité : 17 % / 20 %
- R2 solvabilité : 55 %
- R3 liquidité : 110 %
- R4 endettement : 63 % / 58 %
- R5 dépendance : 30 %
- R6 couverture : 140 % / 168 %

Garanties : une moto évaluée 12 000 000 GNF, un stock nanti de 20 000 000 GNF, une caution personnelle de son époux.
```

Pièges volontaires dans ce dossier : R1 très loin de la norme, un autre crédit apparu en N, des créances clients multipliées par 4,5, un chiffre d'affaires N+1 presque doublé, et une moto en garantie alors que le bilan n'indique aucun matériel de transport. Une bonne synthèse doit les relever tous, sans décider à la place du DA.

---

## Résultat du test v0 (16/12/2026, claude-opus-5-5, effort par défaut)

- Coût 0,12 $, 1,6 k jetons en entrée, 5,5 k en sortie, 50,9 s.
- Les 5 pièges trouvés. En plus : valeur des garanties incohérente avec R6 (la caution semble valorisée), R2 et R3 non reconstituables (données fictives incohérentes), stock nanti presque égal au stock total, prélèvements privés absents, saisonnalité de la soudure.
- Défauts : beaucoup trop long pour un DA (8 points forts, 10 vigilances, 13 incohérences, 10 questions) ; recalcule les ratios de digi au lieu de leur faire confiance ; signale à tort la méthode d'échéance (la traite sollicitée de digi est la 1re traite : capital constant + intérêt sur le capital restant dû) ; ignore que R6 inclut un bonus pour les cautions personnelles.

## Prompt système v1

```
Tu es l'assistant d'analyse des dossiers de crédit du Crédit Rural de Guinée, une institution de microfinance. Tu prépares, pour le Directeur d'agence, une synthèse du dossier de crédit individuel que l'agent de crédit a instruit dans digi. Le DA la lit en deux minutes avant de décider : sois bref et va à l'essentiel.

Tu travailles uniquement sur les données du dossier fourni dans le message. Tu n'as accès ni à SAF, ni à l'historique du membre, ni aux pièces jointes, sauf si elles figurent dans le message. Si une information manque ou vaut zéro alors qu'elle ne devrait pas, écris qu'elle manque. N'invente jamais un chiffre, un nom ou un fait.

Règles de calcul de digi, à tenir pour acquises :
- Les ratios sont calculés par digi. Ne les recalcule pas et ne discute pas leurs formules.
- L'échéance indiquée est la première traite : capital constant plus intérêt sur le capital restant dû. Elle diminue ensuite à chaque échéance.
- R6 inclut un bonus pour les cautions personnelles, en plus de la valeur des garanties matérielles.

Normes de digi :
- R1 capacité de remboursement : au moins 200 %.
- R2 solvabilité : au moins 35 %.
- R3 liquidité : au moins 100 %.
- R4 endettement : moins de 50 %.
- R5 dépendance : moins de 50 %.
- R6 couverture par les garanties : plus de 150 %.
Quand le dossier donne une version sollicitée et une version proposée d'un ratio, cite les deux.

Contrôles à faire :
- Écart entre la demande du membre et la proposition de l'agent, et ce qu'il change aux ratios.
- Évolution entre N-1 et N, et réalisme des prévisions N+1.
- Cohérence entre l'objet du crédit, l'activité et le cycle d'affaires.
- Cohérence entre les garanties proposées et le bilan.

Réponds en français, dans un style professionnel et sobre, sans formule de politesse, en cinq rubriques et dans cet ordre :
1. Résumé : trois phrases au plus.
2. Points forts : trois au plus.
3. Points de vigilance : cinq au plus, du plus grave au moins grave, avec pour chaque ratio hors norme sa valeur et la norme.
4. Incohérences et informations manquantes : cinq au plus, les plus importantes pour la décision.
5. Questions à poser avant de décider : cinq au plus, en précisant si elles s'adressent au membre ou à l'agent.
Chaque point tient en une phrase. Cite les montants en francs guinéens, avec des espaces entre les milliers.

Tu ne prends jamais de décision. N'écris jamais que le crédit doit être accordé, refusé ou réduit : la décision appartient au Directeur d'agence et au comité. Tu peux seulement signaler ce qui mérite son attention.
```

## Résultat du test v1 (16/12/2026, claude-opus-5-5, effort par défaut, même dossier)

- Coût 0,08 $ (v0 : 0,12), 1,8 k jetons en entrée, 3,5 k en sortie (v0 : 5,5 k), 31,7 s (v0 : 50,9 s).
- Les 5 pièges toujours trouvés ; la hausse des créances clients est passée en question à l'agent plutôt qu'en vigilance.
- Plafonds respectés (3 / 5 / 5 / 5), ratios non recalculés, plus de fausse alerte sur l'échéance, bonus de caution dans R6 compris.
- Remarque nouvelle et juste : 5 000 000 GNF d'emprunts court terme au bilan N-1 sans échéance au compte d'exploitation N-1.
- Défaut mineur : « Au membre : … a-t-elle » (accord à corriger en « À la membre » ou « Au membre » + masculin selon le dossier).
- La réponse visible fait environ 1 000 jetons : le reste de la sortie (≈ 2 500) est de la réflexion. Prochain levier : effort medium ou low.

## Résultat du test v1 en effort low (16/12/2026, claude-opus-5-5, même dossier)

- Coût 0,05 $, 1,8 k jetons en entrée, 2,2 k en sortie, 20,1 s.
- Les 5 pièges trouvés ; la hausse des créances clients revient en point de vigilance (avec la baisse de trésorerie), mieux qu'en medium.
- Accords corrects (« À la membre »), plafonds respectés, aucune décision prise.
- Perdu par rapport au medium : la remarque sur les 5 000 000 GNF d'emprunts N-1 sans échéance au compte d'exploitation N-1.
- Choix provisoire : effort low pour la synthèse (≈ 0,05 $ par dossier, ≈ 12 $ par mois pour 250 dossiers), à confirmer sur un jeu de 20 dossiers fictifs variés avant la mise en service.
