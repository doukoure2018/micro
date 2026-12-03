package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.PhotoEcartDtos.CompteClientRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.DetailCouple;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.DetailsVariations;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.DivergenceRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.EcritureSansMouvementRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.ExplicationRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.MouvementSansEcritureRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointJour;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointExcluDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCompteDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCoupleDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationsDto;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Le classeur de l'onglet « Variations » : ce qui a bouge entre deux photos, par compte comptable
 * puis par couple (point de service, compte), les points de service exclus, et le resume des
 * operations quand l'outil l'a lu. Feuille de travail de la comptabilite et de la DSIG.
 *
 * <p>Depuis V226, le classeur descend jusqu'aux transactions : ecritures sans mouvement,
 * mouvements sans ecriture, comptes clients touches et soldes divergents, une ligne par
 * transaction, chacune portant sa delegation, son agence, son point de service et son compte
 * comptable — un filtre Excel isole un couple. Dans chaque feuille, un couple se lit de sa plus
 * forte contribution a la plus faible, et la colonne « Variation du couple » permet de verifier
 * que les contributions l'expliquent.</p>
 *
 * <p>Pas d'{@code autoSizeColumn} : aucune police dans les images de production, l'appel fait
 * tomber tout l'export ({@link ExcelLargeurs}).</p>
 */
public final class VariationEcartsExcelUtils {

    private VariationEcartsExcelUtils() {
    }

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FMT_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter FMT_SECONDE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private static final Map<String, String> MODULES = Map.of(
            "COMPTES", "Comptes clients", "CREDITS", "Crédits", "DAT", "Dépôts à terme");
    private static final Map<String, String> ETATS_SUIVI = Map.of(
            "A_INSTRUIRE", "À instruire", "EXPLIQUEE", "Expliquée", "CORRIGEE_SAF", "Corrigée dans SAF",
            "CONFIRMEE", "Confirmée par la photo", "STRUCTUREL", "Écart structurel accepté");

    private static final String[] ENTETES_COMPTE = {
            "Compte comptable", "Produits", "PS qui bougent", "Variation nette (GNF)", "Variation absolue (GNF)",
            "Côté dominant", "Apparus", "Aggravés", "Réduits", "Résolus", "Lignes nouvelles", "Lignes disparues", "Mouvements",
            "Creusé (GNF)", "Résorbé (GNF)", "Bilan"
    };
    /** « Se dégrade » quand les écarts du compte se creusent plus qu'ils ne se résorbent ; le signe de la variation ne le dit pas. */
    static String bilan(java.math.BigDecimal creuse, java.math.BigDecimal resorbe) {
        int sens = (creuse == null ? java.math.BigDecimal.ZERO : creuse).compareTo(resorbe == null ? java.math.BigDecimal.ZERO : resorbe);
        return sens > 0 ? "Se dégrade" : sens < 0 ? "S'améliore" : "Stable";
    }

    private static final String[] ENTETES_COUPLE = {
            "Délégation", "Agence", "Point de service", "Code PS", "Compte comptable", "Produits",
            "Écart référence (GNF)", "Écart du jour (GNF)", "Variation (GNF)", "Δ solde client (GNF)",
            "Δ solde comptable (GNF)", "État référence", "État du jour", "Statut", "Côté", "Explication",
            "Suivi", "Opérations de la fenêtre", "Anomalies", "Poids des anomalies (GNF)",
            "Sans écriture", "Montant sans écriture (GNF)", "Écritures sans mouvement",
            "Montant sans mouvement (GNF)", "Opération dominante", "Comptes clients touchés",
            "Mouvements nets du flux (GNF)", "Δ client − mouvements nets (GNF)", "Soldes divergents", "Somme des restes (GNF)",
            "Non expliqué (GNF)", "Opérations à cheval sur deux fenêtres", "Montant à cheval (GNF)", "Cause (verdict)",
            "Détail des transactions"
    };
    /** Les colonnes qui situent une ligne de detail : communes aux quatre feuilles de transactions. */
    private static final String[] ENTETES_SITUATION = {
            "Délégation", "Agence", "Point de service", "Code PS", "Compte comptable", "Variation du couple (GNF)"
    };
    private static final String[] ENTETES_ECRITURES = {
            "N° d'écriture", "Ligne", "Date et heure", "Système", "Type", "Libellé du type", "Sens", "Montant (GNF)",
            "Contribution à l'écart (GNF)", "Usager", "Libellé", "Classe"
    };
    private static final String[] ENTETES_MOUVEMENTS = {
            "N° de mouvement", "Date et heure", "Type", "Libellé du type", "Compte client", "Produit", "Sens",
            "Montant (GNF)", "Contribution à l'écart (GNF)", "Usager", "Libellé", "Classe"
    };
    private static final String[] ENTETES_CLIENTS = {
            "Compte client", "Produit", "Mouvements", "Mouvements nets (GNF)", "Anomalies", "Poids des anomalies (GNF)"
    };
    private static final String[] ENTETES_DIVERGENCES = {
            "Compte client", "Produit", "Solde référence (GNF)", "Solde du jour (GNF)", "Δ solde (GNF)",
            "Mouvements nets (GNF)", "Reste : Δ solde − mouvements (GNF)", "Note"
    };

    /** Le classeur sans detail des transactions (photo sans explication, ou appel ancien). */
    public static byte[] classeur(String module, VariationsDto v) throws IOException {
        return classeur(module, v, DetailsVariations.vides());
    }

    public static byte[] classeur(String module, VariationsDto v, DetailsVariations details) throws IOException {
        DetailsVariations d = details == null ? DetailsVariations.vides() : details;
        Map<String, VariationCoupleDto> couples = new HashMap<>();
        for (VariationCoupleDto c : v.couples()) {
            couples.put(cle(c.codAgencia(), c.compteComptable()), c);
        }
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle titre = styleTitre(wb), entete = styleEntete(wb), texte = styleTexte(wb),
                    nombre = styleNombre(wb), signe = styleSigne(wb), entier = styleEntier(wb);

            // ---- Feuille 1 : par compte comptable
            Sheet f = wb.createSheet("Par compte");
            int l = 0;
            cellule(f, l++, 0, "Variations des écarts de rapprochement — " + MODULES.getOrDefault(module, module), titre);
            String periode = v.reference() == null || v.photo() == null ? "une seule photo : rien à comparer"
                    : "du " + v.reference().jour().format(FMT) + " au " + v.photo().jour().format(FMT);
            cellule(f, l++, 0, periode + " · " + v.pointsCompares() + " point(s) de service comparés · variations sous "
                    + montant(v.seuil()) + " GNF masquées · " + v.nbCouples() + " couple(s) qui bougent", texte);
            if (v.reference() != null && v.reference().borneMouvement() != null && v.photo() != null
                    && v.photo().borneMouvement() != null) {
                cellule(f, l++, 0, "Mouvements de comptes clients bornés par numéro : du n° "
                        + (v.reference().borneMouvement() + 1) + " au n° " + v.photo().borneMouvement()
                        + " (une paire à cheval sur deux fenêtres n'est pas une anomalie : elle se compense à la photo suivante)", texte);
            }
            cellule(f, l++, 0, "Écarts qui se creusent : " + montant(v.sommeAggravations()) + " GNF · qui se résorbent : "
                    + montant(v.sommeResolutions()) + " GNF · part des 5 premiers comptes : "
                    + (v.partCinqPremiers() == null ? "—" : v.partCinqPremiers().movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP) + " %")
                    + " · exporté le " + LocalDateTime.now().format(FMT_HEURE), texte);
            l++;
            Row e1 = ligne(f, l++);
            for (int i = 0; i < ENTETES_COMPTE.length; i++) {
                cel(e1, i, ENTETES_COMPTE[i], entete);
            }
            for (VariationCompteDto c : v.comptes()) {
                Row r = ligne(f, l++);
                cel(r, 0, nvl(c.compteComptable()), texte);
                cel(r, 1, nvl(c.produits()), texte);
                num(r, 2, c.nbPoints(), entier);
                num(r, 3, c.variationNette(), signe);
                num(r, 4, c.variationAbsolue(), nombre);
                cel(r, 5, nvl(c.coteDominant()), texte);
                num(r, 6, c.nbApparus(), entier);
                num(r, 7, c.nbAggraves(), entier);
                num(r, 8, c.nbReduits(), entier);
                num(r, 9, c.nbResolus(), entier);
                num(r, 10, c.nbNouvelles(), entier);
                num(r, 11, c.nbDisparues(), entier);
                num(r, 12, c.nbMouvements(), entier);
                num(r, 13, c.creuse(), nombre);
                num(r, 14, c.resorbe(), nombre);
                cel(r, 15, bilan(c.creuse(), c.resorbe()), texte);
            }
            ExcelLargeurs.ajuster(f, ENTETES_COMPTE.length);

            // ---- Feuille 2 : par couple (point de service, compte)
            Sheet g = wb.createSheet("Par point de service");
            int m = 0;
            Row e2 = ligne(g, m++);
            for (int i = 0; i < ENTETES_COUPLE.length; i++) {
                cel(e2, i, ENTETES_COUPLE[i], entete);
            }
            for (VariationCoupleDto c : v.couples()) {
                Row r = ligne(g, m++);
                cel(r, 0, nvl(c.libelleDelegation()), texte);
                cel(r, 1, nvl(c.libelleAgence()), texte);
                cel(r, 2, nvl(c.libellePoint()), texte);
                cel(r, 3, nvl(c.codAgencia()), texte);
                cel(r, 4, nvl(c.compteComptable()), texte);
                cel(r, 5, nvl(c.produits()), texte);
                num(r, 6, c.ecartReference(), signe);
                num(r, 7, c.ecartJour(), signe);
                num(r, 8, c.variation(), signe);
                num(r, 9, c.variationClient(), signe);
                num(r, 10, c.variationComptable(), signe);
                cel(r, 11, nvl(c.etatReference()), texte);
                cel(r, 12, nvl(c.etatJour()), texte);
                cel(r, 13, nvl(c.statut()), texte);
                cel(r, 14, nvl(c.cote()), texte);
                cel(r, 15, nvl(c.explication()), texte);
                cel(r, 16, c.suiviEtat() == null ? "" : ETATS_SUIVI.getOrDefault(c.suiviEtat(), c.suiviEtat())
                        + (c.suiviId() == null ? "" : " (fiche " + c.suiviId() + ")"), texte);
                ExplicationRecue o = c.operations();
                if (o == null) {
                    cel(r, 17, "non lu", texte);
                } else {
                    cel(r, 17, (o.fenetreDu() == null ? "" : o.fenetreDu().format(FMT)) + " → veille du "
                            + (o.fenetreAu() == null ? "" : o.fenetreAu().format(FMT)) + " · "
                            + nvl(o.nbOperations()) + " mouvement(s)", texte);
                    num(r, 18, o.nbAnomalies(), entier);
                    num(r, 19, o.montantAnomalies(), signe);
                    num(r, 20, o.nbSansEcriture(), entier);
                    num(r, 21, o.montantSansEcriture(), signe);
                    num(r, 22, o.nbSansMouvement(), entier);
                    num(r, 23, o.montantSansMouvement(), signe);
                    cel(r, 24, nvl(o.operationDominante()), texte);
                    num(r, 25, o.nbComptesClients(), entier);
                    num(r, 26, o.montantNetFlux(), signe);
                    if (o.montantNetFlux() != null && c.variationClient() != null) {
                        // Quand tout est apparie et que ce reste n'est pas nul, ce sont les soldes
                        // clients qui ne suivent pas leurs mouvements (Sinko, 25→26/11/2026).
                        num(r, 27, c.variationClient().subtract(o.montantNetFlux()), signe);
                    }
                    num(r, 28, o.nbDivergences(), entier);
                    num(r, 29, o.montantDivergences(), signe);
                    num(r, 30, o.nonExplique(), signe);
                    num(r, 31, o.nbDecalage(), entier);
                    num(r, 32, o.montantDecalage(), signe);
                    cel(r, 33, nvl(o.verdict()), texte);
                    cel(r, 34, completude(o, c, d), texte);
                }
            }
            ExcelLargeurs.ajuster(g, ENTETES_COUPLE.length);

            // ---- Feuilles 3 a 6 : les transactions, couple par couple
            feuilleDetail(wb, "Écritures sans mouvement", ENTETES_ECRITURES, d.ecritures(), couples,
                    EcritureSansMouvementRecue::contribution, (r, col, e) -> {
                        cel(r, col, nvl(e.numeroEcriture()), texte);
                        num(r, col + 1, e.ligne(), entier);
                        cel(r, col + 2, e.date() == null ? "" : e.date().format(FMT_SECONDE), texte);
                        cel(r, col + 3, nvl(e.systeme()), texte);
                        cel(r, col + 4, nvl(e.type()), texte);
                        cel(r, col + 5, nvl(e.libelleType()), texte);
                        cel(r, col + 6, nvl(e.sens()), texte);
                        num(r, col + 7, e.montant(), nombre);
                        num(r, col + 8, e.contribution(), signe);
                        cel(r, col + 9, nvl(e.usager()), texte);
                        cel(r, col + 10, nvl(e.libelle()), texte);
                        cel(r, col + 11, nvl(e.classe()), texte);
                    }, texte, entete, signe,
                    "Écritures comptables de la fenêtre sans mouvement de compte client en face : régularisations, "
                            + "corrections, écritures manuelles. Les plus lourdes d'abord, 50 au plus par couple.");
            feuilleDetail(wb, "Mouvements sans écriture", ENTETES_MOUVEMENTS, d.mouvements(), couples,
                    MouvementSansEcritureRecue::contribution, (r, col, mv) -> {
                        cel(r, col, nvl(mv.numeroMouvement()), texte);
                        cel(r, col + 1, mv.date() == null ? "" : mv.date().format(FMT_SECONDE), texte);
                        cel(r, col + 2, nvl(mv.type()), texte);
                        cel(r, col + 3, nvl(mv.libelleType()), texte);
                        cel(r, col + 4, nvl(mv.compteClient()), texte);
                        cel(r, col + 5, nvl(mv.produit()), texte);
                        cel(r, col + 6, nvl(mv.sens()), texte);
                        num(r, col + 7, mv.montant(), nombre);
                        num(r, col + 8, mv.contribution(), signe);
                        cel(r, col + 9, nvl(mv.usager()), texte);
                        cel(r, col + 10, nvl(mv.libelle()), texte);
                        cel(r, col + 11, nvl(mv.classe()), texte);
                    }, texte, entete, signe,
                    "Mouvements de comptes clients de la fenêtre sans écriture comptable, ou dont l'écriture est passée "
                            + "sur un autre compte. Les plus lourds d'abord, 50 au plus par couple.");
            feuilleDetail(wb, "Comptes clients touchés", ENTETES_CLIENTS, d.comptesClients(), couples,
                    c -> c.montantAnomalies() != null && c.montantAnomalies().signum() != 0 ? c.montantAnomalies() : c.montantNet(),
                    (r, col, c) -> {
                        cel(r, col, nvl(c.compteClient()), texte);
                        cel(r, col + 1, nvl(c.produit()), texte);
                        num(r, col + 2, c.nbMouvements(), entier);
                        num(r, col + 3, c.montantNet(), signe);
                        num(r, col + 4, c.nbAnomalies(), entier);
                        num(r, col + 5, c.montantAnomalies(), signe);
                    }, texte, entete, signe,
                    "Comptes clients qui ont bougé dans la fenêtre, ceux en anomalie d'abord.");
            feuilleDetail(wb, "Soldes divergents", ENTETES_DIVERGENCES, d.divergences(), couples,
                    DivergenceRecue::reste, (r, col, x) -> {
                        cel(r, col, nvl(x.compteClient()), texte);
                        cel(r, col + 1, nvl(x.produit()), texte);
                        num(r, col + 2, x.soldeAvant(), signe);
                        num(r, col + 3, x.soldeApres(), signe);
                        num(r, col + 4, x.deltaSolde(), signe);
                        num(r, col + 5, x.mouvementsNet(), signe);
                        num(r, col + 6, x.reste(), signe);
                        cel(r, col + 7, nvl(x.note()), texte);
                    }, texte, entete, signe,
                    "Comptes clients dont le solde n'a pas bougé comme leurs mouvements : l'anomalie est côté client, "
                            + "pas côté comptabilité.");

            // ---- Jour par jour, quand la comparaison couvre plusieurs photos (etat de la semaine)
            if (d.jours() != null && d.jours().size() > 2) {
                Sheet jp = wb.createSheet("Jour par jour");
                int n = 0;
                cellule(jp, n++, 0, "L'écart total du réseau à chaque photo de la période — la courbe de l'écran, en chiffres", texte);
                String[] entetes = {"Jour", "Données SAF du", "Écart total (GNF)", "Variation (GNF)", "Lignes en écart",
                        "Points lus", "Points attendus", "Photo complète"};
                Row e = ligne(jp, n++);
                for (int i = 0; i < entetes.length; i++) {
                    cel(e, i, entetes[i], entete);
                }
                PointJour precedent = null;
                for (PointJour p : d.jours()) {
                    Row r = ligne(jp, n++);
                    cel(r, 0, p.jour().format(FMT), texte);
                    cel(r, 1, p.dateDonnees() == null ? "" : p.dateDonnees().format(FMT_HEURE), texte);
                    num(r, 2, p.ecartTotal(), signe);
                    num(r, 3, precedent == null || precedent.ecartTotal() == null || p.ecartTotal() == null ? null
                            : p.ecartTotal().subtract(precedent.ecartTotal()), signe);
                    num(r, 4, p.nbEcarts(), entier);
                    num(r, 5, p.pointsLus(), entier);
                    num(r, 6, p.pointsAttendus(), entier);
                    cel(r, 7, p.complete() ? "oui" : "non : ne pas lire une baisse comme une amélioration", texte);
                    precedent = p;
                }
                ExcelLargeurs.ajuster(jp, entetes.length);
            }

            // ---- Points de service exclus, en dernier
            if (v.pointsExclus() != null && !v.pointsExclus().isEmpty()) {
                Sheet h = wb.createSheet("Points exclus");
                int n = 0;
                cellule(h, n++, 0, "Points de service présents dans une seule des deux photos : comparés à rien, "
                        + "une disparition due à une photo incomplète n'est pas une correction", texte);
                Row e3 = ligne(h, n++);
                String[] entetes = {"Code PS", "Point de service", "Présent le jour", "Présent en référence"};
                for (int i = 0; i < entetes.length; i++) {
                    cel(e3, i, entetes[i], entete);
                }
                for (PointExcluDto p : v.pointsExclus()) {
                    Row r = ligne(h, n++);
                    cel(r, 0, nvl(p.codAgencia()), texte);
                    cel(r, 1, nvl(p.libellePoint()), texte);
                    cel(r, 2, p.dansJour() ? "oui" : "non", texte);
                    cel(r, 3, p.dansReference() ? "oui" : "non", texte);
                }
                ExcelLargeurs.ajuster(h, entetes.length);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** Ecrit une ligne de detail a partir de la colonne {@code col}. */
    @FunctionalInterface
    private interface Ecrivain<T> {
        void ecrire(Row r, int col, T ligne);
    }

    /**
     * Une feuille de transactions : seules les lignes des couples en variation, triees par point
     * de service, compte, puis contribution absolue decroissante. Absente quand rien ne s'y range,
     * pour ne pas laisser croire a une feuille vide par absence d'anomalie.
     */
    private static <T> void feuilleDetail(Workbook wb, String nom, String[] entetes, List<DetailCouple<T>> lignes,
                                          Map<String, VariationCoupleDto> couples, Function<T, BigDecimal> poids,
                                          Ecrivain<T> ecrivain, CellStyle texte, CellStyle entete, CellStyle signe,
                                          String legende) {
        List<DetailCouple<T>> retenues = new ArrayList<>();
        for (DetailCouple<T> l : lignes == null ? List.<DetailCouple<T>>of() : lignes) {
            if (couples.containsKey(cle(l.codAgencia(), l.compteComptable()))) {
                retenues.add(l);
            }
        }
        if (retenues.isEmpty()) {
            return;
        }
        retenues.sort(Comparator.comparing((DetailCouple<T> l) -> nvl(l.codAgencia()))
                .thenComparing(l -> nvl(l.compteComptable()))
                .thenComparing(l -> abs(poids.apply(l.ligne())), Comparator.reverseOrder()));
        Sheet f = wb.createSheet(nom);
        int n = 0;
        cellule(f, n++, 0, legende + " Fenêtre : celle de la photo lue, depuis la photo qui la précède "
                + "(sur une comparaison d'une semaine, le dernier jour seulement).", texte);
        Row e = ligne(f, n++);
        int k = 0;
        for (String t : ENTETES_SITUATION) {
            cel(e, k++, t, entete);
        }
        for (String t : entetes) {
            cel(e, k++, t, entete);
        }
        for (DetailCouple<T> l : retenues) {
            VariationCoupleDto c = couples.get(cle(l.codAgencia(), l.compteComptable()));
            Row r = ligne(f, n++);
            cel(r, 0, nvl(c.libelleDelegation()), texte);
            cel(r, 1, nvl(c.libelleAgence()), texte);
            cel(r, 2, nvl(c.libellePoint()), texte);
            cel(r, 3, nvl(c.codAgencia()), texte);
            cel(r, 4, nvl(c.compteComptable()), texte);
            num(r, 5, c.variation(), signe);
            ecrivain.ecrire(r, ENTETES_SITUATION.length, l.ligne());
        }
        f.createFreezePane(0, 2);
        ExcelLargeurs.ajuster(f, ENTETES_SITUATION.length + entetes.length);
    }

    /**
     * « complet », ou ce qui manque : une liste plafonnee par l'outil, ou une photo prise avant
     * que l'outil n'emporte ce detail. Un manque est ecrit, jamais laisse en feuille vide muette.
     */
    static String completude(ExplicationRecue o, VariationCoupleDto c, DetailsVariations d) {
        String cle = cle(c.codAgencia(), c.compteComptable());
        List<String> manques = new ArrayList<>();
        manque(manques, "écritures", o.nbSansMouvement(), compter(d.ecritures(), cle));
        manque(manques, "mouvements", o.nbSansEcriture(), compter(d.mouvements(), cle));
        manque(manques, "comptes clients", o.nbComptesClients(), compter(d.comptesClients(), cle));
        manque(manques, "soldes divergents", o.nbDivergences(), compter(d.divergences(), cle));
        return manques.isEmpty() ? "complet" : "détail incomplet : " + String.join(", ", manques);
    }

    private static void manque(List<String> manques, String quoi, Integer attendu, int lu) {
        if (attendu != null && attendu > lu) {
            manques.add(lu + " " + quoi + " sur " + attendu);
        }
    }

    private static <T> int compter(List<DetailCouple<T>> lignes, String cle) {
        int n = 0;
        for (DetailCouple<T> l : lignes == null ? List.<DetailCouple<T>>of() : lignes) {
            if (cle.equals(cle(l.codAgencia(), l.compteComptable()))) {
                n++;
            }
        }
        return n;
    }

    private static String cle(String codAgencia, String compte) {
        return nvl(codAgencia) + "|" + nvl(compte);
    }

    private static BigDecimal abs(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v.abs();
    }

    public static String nomFichier(String module, VariationsDto v) {
        LocalDate ref = v.reference() == null ? null : v.reference().jour();
        LocalDate jour = v.photo() == null ? LocalDate.now() : v.photo().jour();
        return "Variations_ecarts_" + module + "_" + (ref == null ? "" : ref + "_") + jour + ".xlsx";
    }

    // ---- outils

    private static Row ligne(Sheet f, int l) {
        Row r = f.getRow(l);
        return r == null ? f.createRow(l) : r;
    }

    private static void cellule(Sheet f, int l, int c, String v, CellStyle style) {
        cel(ligne(f, l), c, v, style);
    }

    private static void cel(Row r, int c, String v, CellStyle style) {
        Cell cell = r.createCell(c);
        cell.setCellValue(v == null ? "" : v);
        cell.setCellStyle(style);
    }

    private static void num(Row r, int c, Number v, CellStyle style) {
        Cell cell = r.createCell(c);
        if (v != null) {
            cell.setCellValue(v.doubleValue());
        }
        cell.setCellStyle(style);
    }

    private static String montant(BigDecimal v) {
        return v == null ? "—" : String.format("%,.2f", v).replace(',', ' ').replace('.', ',');
    }

    private static String nvl(Object s) {
        return s == null ? "" : String.valueOf(s);
    }

    private static CellStyle styleTitre(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        f.setFontHeightInPoints((short) 12);
        s.setFont(f);
        return s;
    }

    private static CellStyle styleEntete(Workbook wb) {
        CellStyle s = base(wb);
        Font f = wb.createFont();
        f.setBold(true);
        f.setFontHeightInPoints((short) 10);
        s.setFont(f);
        s.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        s.setWrapText(true);
        return s;
    }

    private static CellStyle styleTexte(Workbook wb) {
        return base(wb);
    }

    private static CellStyle styleNombre(Workbook wb) {
        CellStyle s = base(wb);
        s.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
        return s;
    }

    private static CellStyle styleSigne(Workbook wb) {
        CellStyle s = base(wb);
        s.setDataFormat(wb.createDataFormat().getFormat("#,##0.00;[Red]-#,##0.00"));
        return s;
    }

    private static CellStyle styleEntier(Workbook wb) {
        CellStyle s = base(wb);
        s.setDataFormat(wb.createDataFormat().getFormat("#,##0"));
        return s;
    }

    private static CellStyle base(Workbook wb) {
        CellStyle s = wb.createCellStyle();
        s.setBorderBottom(BorderStyle.THIN);
        s.setBorderTop(BorderStyle.THIN);
        s.setBorderLeft(BorderStyle.THIN);
        s.setBorderRight(BorderStyle.THIN);
        return s;
    }
}
