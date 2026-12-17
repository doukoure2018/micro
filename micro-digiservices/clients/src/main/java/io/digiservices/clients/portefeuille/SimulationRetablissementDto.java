package io.digiservices.clients.portefeuille;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Ce que le retablissement d'un credit cloture ecrirait dans SAF, sans rien ecrire (lot 1).
 *
 * <p>Le retablissement remet le credit en cours : {@code MON_SALDO} reprend la somme du capital
 * des echeances ouvertes (elle peut etre nulle quand il ne reste que des interets) et
 * {@code IND_ESTADO} passe de C a D. La simulation dit si le credit y est eligible, pourquoi il
 * ne l'est pas, et montre les valeurs avant et apres.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SimulationRetablissementDto {

    /** Un controle d'eligibilite, tel qu'il est affiche a l'ecran. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ControleDto {
        private String code;
        private String libelle;
        private boolean passe;
        /** Ce que SAF dit pour ce controle, en clair. */
        private String constat;
    }

    /** Tous les controles passent, hors blocage de refinancement. */
    private boolean eligible;
    /** Un credit suivant existe : le retablissement est bloque tant qu'un profil designe ne l'a pas leve. */
    private boolean bloqueRefinancement;
    /** La raison, en une phrase, quand le credit ne peut pas etre retabli tel quel ; null sinon. */
    private String motifRefus;

    private String etatAvant;
    private BigDecimal soldeAvant;
    private LocalDate dateClotureAvant;
    private String etatApres;
    private BigDecimal soldeApres;

    private Integer nbEcheances;
    private BigDecimal capitalOuvert;
    private BigDecimal interetsOuverts;
    private BigDecimal autresOuverts;
    private BigDecimal resteTotal;
    /** Le credit ne garde que des interets : seul l'etat change, le solde reste nul. */
    private boolean interetsSeuls;

    private BigDecimal soldeCompteRemb;
    /** Le compte couvre le reste du : un prelevement peut suivre le retablissement. */
    private boolean compteCouvreLeReste;
    private Long creditSuivant;

    /**
     * Le compte SAF de digi a-t-il le droit de modifier PR.PR_CREDITOS en production ? null tant
     * que SAF ne l'a pas dit (lecture du catalogue impossible).
     */
    private Boolean ecritureProductionPossible;

    @Builder.Default
    private List<ControleDto> controles = new ArrayList<>();
}
