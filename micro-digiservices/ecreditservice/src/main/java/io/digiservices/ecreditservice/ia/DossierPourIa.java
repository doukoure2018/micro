package io.digiservices.ecreditservice.ia;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Met le dossier de credit en texte pour le modele (V241). Fonction pure : elle ne recoit que
 * des donnees deja depouillees de toute identite (ni nom, ni numero de membre, ni telephone,
 * ni piece, ni adresse) et n'en ajoute aucune. Le numero interne de la demande n'identifie
 * pas le membre hors de digi.
 */
public final class DossierPourIa {

    private DossierPourIa() {
    }

    /**
     * @param synthese les champs d'AnalyseSyntheseDto, par nom (montants, bilans, exploitation, ratios)
     * @param profil   le profil sans identite du membre
     */
    public static String construire(Long demandeId, Map<String, Object> synthese, Map<String, Object> profil,
                                    List<Map<String, Object>> garanties, List<Map<String, Object>> cautions) {
        StringBuilder t = new StringBuilder();
        t.append("Dossier de crédit individuel n° ").append(demandeId).append("\n\n");

        t.append("Membre :\n");
        ligne(t, "Genre", profil.get("genre"));
        ligne(t, "Âge", profil.get("age") == null ? null : profil.get("age") + " ans");
        ligne(t, "Situation matrimoniale", profil.get("situation_matrimoniale"));
        ligne(t, "Personnes à charge", profil.get("nombre_personne_en_charge"));
        ligne(t, "Enfants scolarisés", profil.get("nombre_personne_scolarise"));
        ligne(t, "Catégorie", profil.get("categorie"));
        ligne(t, "Activité", profil.get("type_activite"));
        ligne(t, "Sous-activité", profil.get("sous_activite"));
        ligne(t, "Secteur", profil.get("secteur_activite"));
        ligne(t, "Profession", profil.get("profession"));
        ligne(t, "Description de l'activité", profil.get("description_activite"));
        ligne(t, "Ancienneté de l'activité", profil.get("nombre_annee_activite") == null ? null
                : profil.get("nombre_annee_activite") + " ans");

        t.append("\nDemande du membre :\n");
        ligne(t, "Statut du crédit", profil.get("statut_credit"));
        ligne(t, "Rang du crédit", profil.get("rang_credit"));
        ligne(t, "Objet", synthese.get("objectCredit"));
        ligne(t, "Détail de l'objet", profil.get("detail_object_credit"));
        ligne(t, "Montant demandé", gnf(synthese.get("montantDemande")));
        ligne(t, "Durée", mois(synthese.get("dureeDemande")));
        ligne(t, "Nombre d'échéances", synthese.get("nombreEcheance"));
        ligne(t, "Périodicité", synthese.get("periodiciteRemboursement"));
        ligne(t, "Taux d'intérêt", synthese.get("tauxInteret") == null ? null : synthese.get("tauxInteret") + " % par mois");
        ligne(t, "Première échéance sollicitée", gnf(synthese.get("echeance")));
        ligne(t, "Différé", mois(profil.get("periode_differe")));

        t.append("\nProposition de l'agent de crédit :\n");
        if (Boolean.TRUE.equals(synthese.get("propositionSaisie"))) {
            ligne(t, "Montant proposé", gnf(synthese.get("montantPropose")));
            ligne(t, "Durée proposée", mois(synthese.get("dureeProposee")));
            ligne(t, "Nombre d'échéances", synthese.get("nombreEcheancePropose"));
            ligne(t, "Périodicité", synthese.get("periodiciteProposee"));
            ligne(t, "Taux d'intérêt", synthese.get("tauxInteretPropose") == null ? null
                    : synthese.get("tauxInteretPropose") + " % par mois");
            ligne(t, "Première échéance proposée", gnf(synthese.get("echeanceProposee")));
        } else {
            t.append("- Aucune proposition saisie : l'agent reprend la demande du membre telle quelle.\n");
        }

        t.append("\nAnalyse :\n");
        ligne(t, "Date d'évaluation", synthese.get("dateEvaluation"));
        ligne(t, "Cycle d'affaires", synthese.get("cycleAffaires"));
        ligne(t, "Durée du cycle", mois(synthese.get("facteurCycle")));
        ligne(t, "Type de crédit", synthese.get("typeCdr"));

        t.append("\nBilan (N-1 / N), en GNF :\n");
        for (String[] l : BILAN) {
            deux(t, l[1], synthese.get(l[0] + "N1"), synthese.get(l[0] + "N"));
        }

        t.append("\nCompte d'exploitation par cycle d'affaires (N-1 / N / N+1 prévu), en GNF :\n");
        for (String[] l : EXPLOITATION) {
            trois(t, l[1], synthese.get(l[0] + "N1"), synthese.get(l[0] + "N"), synthese.get(l[0] + "Nplus1"));
        }

        t.append("\nBesoin en crédit évalué par l'agent, en GNF :\n");
        ligne(t, "Besoin réel d'investissement", gnf(synthese.get("besoinReelInvestissement")));
        ligne(t, "Coût de l'équipement", gnf(synthese.get("coutEquipement")));
        ligne(t, "Apport personnel", gnf(synthese.get("apportPersonnel")));
        ligne(t, "Besoin réel d'exploitation", gnf(synthese.get("besoinReelExploitation")));
        ligne(t, "Coût d'achat par cycle", gnf(synthese.get("coutAchatCycle")));
        ligne(t, "Nombre de cycles à financer", synthese.get("nbreCycleFinancer"));

        t.append("\nRatios calculés par digi :\n");
        ligne(t, "R1 capacité de remboursement (sollicité / proposé)",
                pct(synthese.get("calcR1Sollicite")) + " / " + pct(synthese.get("calcR1Propose")));
        ligne(t, "R2 solvabilité", pct(synthese.get("calcR2")));
        ligne(t, "R3 liquidité", pct(synthese.get("calcR3")));
        ligne(t, "R4 endettement (sollicité / proposé)",
                pct(synthese.get("calcR4Sollicite")) + " / " + pct(synthese.get("calcR4Propose")));
        ligne(t, "R5 dépendance", pct(synthese.get("calcR5")));
        ligne(t, "R6 couverture par les garanties (sollicité / proposé)",
                pct(synthese.get("calcR6Sollicite")) + " / " + pct(synthese.get("calcR6Propose")));

        t.append("\nGaranties proposées :\n");
        if (garanties.isEmpty()) {
            t.append("- Aucune garantie matérielle enregistrée.\n");
        }
        for (Map<String, Object> g : garanties) {
            t.append("- ").append(texte(g.get("type_garantie"), "Garantie"));
            if (g.get("description_garantie") != null && !String.valueOf(g.get("description_garantie")).isBlank()) {
                t.append(" : ").append(String.valueOf(g.get("description_garantie")).strip());
            }
            t.append(" ; valeur ").append(texte(gnf(g.get("valeur_garantie")), "non renseignée"));
            t.append(" ; valeur retenue ").append(texte(gnf(g.get("valeur_emprunte")), "non renseignée")).append("\n");
        }

        t.append("\nCautions personnelles : ").append(cautions.size()).append("\n");
        for (Map<String, Object> c : cautions) {
            t.append("- Caution : activité ").append(texte(c.get("activite"), "non renseignée"))
                    .append(", profession ").append(texte(c.get("profession"), "non renseignée"))
                    .append(", âge ").append(texte(c.get("age"), "non renseigné")).append("\n");
        }
        return t.toString();
    }

    private static final String[][] BILAN = {
            {"terrain", "Terrain"}, {"batimentMagasin", "Bâtiment, magasin"},
            {"installationAgencement", "Installations, agencements"}, {"materielIndustriel", "Matériel industriel"},
            {"mobilierBureau", "Mobilier de bureau"}, {"materielInformatique", "Matériel informatique"},
            {"materielTransport", "Matériel de transport"}, {"autreImmobilisation", "Autres immobilisations"},
            {"totalImmobilisations", "Total des immobilisations"}, {"stocks", "Stocks"},
            {"creancesClients", "Créances clients"}, {"tresorerieCaisseBanque", "Trésorerie, caisse et banque"},
            {"totalActif", "Total de l'actif"}, {"empruntLongTerme", "Emprunts à long terme"},
            {"empruntCourtTerme", "Emprunts à court terme"}, {"autresDettes", "Autres dettes"},
            {"totalDettes", "Total des dettes"}, {"capitauxPropres", "Capitaux propres"},
            {"fondsRoulement", "Fonds de roulement"}, {"besoinFondsRoulement", "Besoin en fonds de roulement"}};

    private static final String[][] EXPLOITATION = {
            {"chiffreAffaires", "Chiffre d'affaires"}, {"coutAchatMarchandises", "Coût d'achat des marchandises"},
            {"margeBrute", "Marge brute"}, {"salaires", "Salaires"},
            {"prelevementEntrepreneur", "Prélèvements de l'entrepreneur"}, {"loyers", "Loyers"},
            {"transport", "Transport"}, {"electriciteEauTelephone", "Électricité, eau, téléphone"},
            {"fournituresAutresBesoins", "Fournitures et autres besoins"}, {"entretienReparation", "Entretien, réparations"},
            {"carburantLubrifiants", "Carburant, lubrifiants"}, {"publicitePromotion", "Publicité, promotion"},
            {"impotsTaxes", "Impôts et taxes"}, {"fraisBancairesInterets", "Frais bancaires, intérêts"},
            {"echeanceAutreCredit", "Échéance d'un autre crédit"}, {"diversesCharges", "Charges diverses"},
            {"amortissementsProvisions", "Amortissements, provisions"},
            {"autresRevenusHorsActivite", "Autres revenus hors activité"},
            {"totalChargesExploitation", "Total des charges d'exploitation"},
            {"resultatExploitation", "Résultat d'exploitation"}, {"cashFlow", "Cash-flow"},
            {"capaciteRemboursement", "Capacité de remboursement"}};

    private static void ligne(StringBuilder t, String libelle, Object valeur) {
        if (valeur == null || String.valueOf(valeur).isBlank()) {
            return;
        }
        t.append("- ").append(libelle).append(" : ").append(String.valueOf(valeur).strip()).append("\n");
    }

    private static void deux(StringBuilder t, String libelle, Object n1, Object n) {
        t.append("- ").append(libelle).append(" : ").append(nombre(n1)).append(" / ").append(nombre(n)).append("\n");
    }

    private static void trois(StringBuilder t, String libelle, Object n1, Object n, Object nPlus1) {
        t.append("- ").append(libelle).append(" : ").append(nombre(n1)).append(" / ").append(nombre(n))
                .append(" / ").append(nombre(nPlus1)).append("\n");
    }

    private static String texte(Object valeur, String defaut) {
        return valeur == null || String.valueOf(valeur).isBlank() ? defaut : String.valueOf(valeur).strip();
    }

    private static String mois(Object valeur) {
        return valeur == null ? null : valeur + " mois";
    }

    private static String gnf(Object valeur) {
        BigDecimal n = decimal(valeur);
        return n == null ? null : format(n) + " GNF";
    }

    private static String nombre(Object valeur) {
        BigDecimal n = decimal(valeur);
        return n == null ? "non renseigné" : format(n);
    }

    /** Les ratios de digi sont des fractions : 2,0 vaut 200 %. */
    static String pct(Object valeur) {
        BigDecimal n = decimal(valeur);
        return n == null ? "non calculé"
                : n.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).toPlainString() + " %";
    }

    private static String format(BigDecimal n) {
        DecimalFormatSymbols s = new DecimalFormatSymbols(Locale.FRANCE);
        s.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0", s).format(n.setScale(0, RoundingMode.HALF_UP));
    }

    private static BigDecimal decimal(Object valeur) {
        if (valeur == null) {
            return null;
        }
        if (valeur instanceof BigDecimal b) {
            return b;
        }
        try {
            return new BigDecimal(String.valueOf(valeur));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
