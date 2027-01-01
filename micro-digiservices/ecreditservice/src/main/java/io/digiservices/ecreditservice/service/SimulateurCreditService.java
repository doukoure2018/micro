package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.ProduitSimulateurDto;
import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.dto.SimulationCreditRequest;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.exception.ValidationException;
import io.digiservices.ecreditservice.dto.ProduitPublicDto;
import io.digiservices.ecreditservice.dto.SimulationPubliqueRequest;
import io.digiservices.ecreditservice.utils.SimulateurBareme;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Base;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Mode;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Parametres;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Periodicite;
import io.digiservices.ecreditservice.utils.SimulationCreditExcelUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Simulateur de crédit (lot 1, 30/12/2026) : simulation libre, sans dossier, sans écriture.
 *
 * <p>Ouvert aux profils qui parlent de crédit avec un membre ou qui décident d'un dossier :
 * agent d'accueil, agent de crédit, DA/RA, DR, Direction de l'exploitation. La DSIG et le
 * super-administrateur y accèdent pour l'assistance.</p>
 */
@Service
@RequiredArgsConstructor
public class SimulateurCreditService {

    private static final Set<String> ROLES = Set.of("AGENT_CREDIT", "AGENT_ACCUEIL", "DA", "RA", "DR", "SUPER_ADMIN");
    private static final Set<String> SERVICES_MANAGER = Set.of("DE", "DSIG");

    private static final BigDecimal DOUZE = new BigDecimal("12");
    /** Pas un plafond de produit (il n'y en a pas) : une borne de bon sens sur ce qu'on calcule. */
    private static final BigDecimal MONTANT_TECHNIQUE_MAX = new BigDecimal("100000000000");
    private static final List<Periodicite> RYTHMES_PUBLICS =
            List.of(Periodicite.ME, Periodicite.BI, Periodicite.TR, Periodicite.SE);

    private final UserClient userClient;
    private final SimulateurCatalogue catalogue;

    /** Arrondi du montant proposé par le calcul inverse (au millier de francs inférieur). */
    @Value("${ecredit.simulateur.palier-montant:1000}")
    private BigDecimal palierMontant;

    /** Ce dont l'écran a besoin pour s'ouvrir : produits, périodicités, bases, modes. */
    public Map<String, Object> referentiel(String uuid) {
        exigerProfil(uuid);
        List<ProduitSimulateurDto> produits = catalogue.produits();
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("produits", produits);
        // Sans catalogue (SAF injoignable et rien en mémoire), l'écran passe en saisie libre
        ref.put("catalogueDisponible", !produits.isEmpty());
        ref.put("periodicites", Arrays.stream(Periodicite.values())
                .map(p -> Map.of("code", p.name(), "libelle", p.libelle, "mois", p.mois)).toList());
        ref.put("bases", Arrays.stream(Base.values())
                .map(b -> Map.of("code", b.name(), "libelle", b.libelle)).toList());
        ref.put("modes", Arrays.stream(Mode.values())
                .map(m -> Map.of("code", m.name(), "libelle", m.libelle)).toList());
        return ref;
    }

    /** Combien le membre remboursera. */
    public SimulationCreditDto simuler(String uuid, SimulationCreditRequest req) {
        exigerProfil(uuid);
        return simulerSansControle(req);
    }

    /** Combien le membre peut emprunter, d'après ce qu'il peut payer par échéance. */
    public SimulationCreditDto capacite(String uuid, SimulationCreditRequest req) {
        exigerProfil(uuid);
        try {
            ProduitSimulateurDto produit = produitDe(req);
            Parametres p = parametres(req, produit, BigDecimal.ONE);
            BigDecimal montant = SimulateurCreditCalculateur.montantMaximal(p, req.getEcheanceSupportable(), palierMontant);
            Parametres retenu = new Parametres(montant, p.tauxAnnuelPct(), p.dureeMois(), p.differeMois(),
                    p.periodicite(), p.miseEnPlace(), p.premiereEcheance(), p.base(), p.mode(), p.agricole());
            return habiller(SimulateurCreditCalculateur.calculer(retenu), produit, req)
                    .toBuilder().echeanceSupportable(req.getEcheanceSupportable()).build();
        } catch (ValidationException e) {
            throw new ApiException(e.getMessage());
        }
    }

    public byte[] exporter(String uuid, SimulationCreditRequest req) {
        User user = exigerProfil(uuid);
        SimulationCreditDto simulation = req.getEcheanceSupportable() != null && req.getMontant() == null
                ? capacite(uuid, req) : simulerSansControle(req);
        String auteur = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        try {
            return SimulationCreditExcelUtils.classeur(simulation, auteur);
        } catch (IOException e) {
            throw new ApiException("L'export de la simulation a échoué");
        }
    }

    // =====================================================================================

    private SimulationCreditDto simulerSansControle(SimulationCreditRequest req) {
        try {
            ProduitSimulateurDto produit = produitDe(req);
            Parametres p = parametres(req, produit, req.getMontant());
            return habiller(SimulateurCreditCalculateur.calculer(p), produit, req);
        } catch (ValidationException e) {
            throw new ApiException(e.getMessage());
        }
    }

    private ProduitSimulateurDto produitDe(SimulationCreditRequest req) {
        if (req == null) {
            throw new ValidationException("Paramètres de simulation manquants");
        }
        if (req.getTypeCredit() == null) {
            if (!catalogue.produits().isEmpty()) {
                throw new ValidationException("Choisissez un type de crédit");
            }
            return null;   // saisie libre : catalogue SAF indisponible
        }
        ProduitSimulateurDto produit = catalogue.produit(req.getTypeCredit());
        if (produit == null) {
            throw new ValidationException("Ce type de crédit n'est pas ouvert au simulateur");
        }
        return produit;
    }

    private static Parametres parametres(SimulationCreditRequest req, ProduitSimulateurDto produit, BigDecimal montant) {
        BigDecimal taux = req.getTauxAnnuel() != null ? req.getTauxAnnuel()
                : (produit == null ? null : produit.getTauxAnnuel());
        if (taux == null) {
            throw new ValidationException("Indiquez le taux d'intérêt annuel");
        }
        if (req.getDureeMois() == null) {
            throw new ValidationException("Indiquez la durée totale du crédit, en mois");
        }
        Base baseProduit = produit == null ? Base.FORFAIT_360 : Base.valueOf(produit.getBase());
        Mode modeProduit = produit == null ? Mode.DEGRESSIF : Mode.valueOf(produit.getMode());
        return new Parametres(
                montant,
                taux,
                req.getDureeMois(),
                req.getDiffereMois() == null ? 0 : req.getDiffereMois(),
                Periodicite.de(req.getPeriodicite()),
                req.getMiseEnPlace() == null ? LocalDate.now() : req.getMiseEnPlace(),
                req.getPremiereEcheance(),
                Base.de(req.getBase(), baseProduit),
                Mode.de(req.getMode(), modeProduit),
                produit != null && produit.isAgricole());
    }

    /** Ajoute le produit et les écarts avec son catalogue. Une alerte n'empêche pas de simuler. */
    private static SimulationCreditDto habiller(SimulationCreditDto s, ProduitSimulateurDto produit,
                                                SimulationCreditRequest req) {
        if (produit == null) {
            return s.toBuilder()
                    .alertes(List.of("Catalogue des produits SAF indisponible : simulation en saisie libre, "
                            + "sans les frais du produit."))
                    .frais(List.of())
                    .build();
        }
        List<String> alertes = new ArrayList<>();
        if (produit.getMontantMin() != null && s.getMontant().compareTo(produit.getMontantMin()) < 0) {
            alertes.add("Montant inférieur au minimum du produit (" + gnf(produit.getMontantMin()) + ").");
        }
        // Pas d'alerte sur le montant maximal ni sur la durée maximale du catalogue : SAF ne les
        // fait pas respecter (relevé du 01/01/2027 : 95 % des crédits dépannage dépassent le
        // plafond, 84 % des prêts pension la durée), l'alerte sonnait donc presque à chaque fois.
        if (produit.getTauxAnnuel() != null && s.getTauxAnnuel().compareTo(produit.getTauxAnnuel()) != 0) {
            alertes.add("Taux différent de celui du produit (" + produit.getTauxAnnuel().stripTrailingZeros().toPlainString()
                    + " % l'an).");
        }
        if (!s.getMode().equals(produit.getMode())) {
            alertes.add("Mode de remboursement différent de l'usage du produit ("
                    + Mode.valueOf(produit.getMode()).libelle.toLowerCase() + ").");
        } else if (!Mode.LINEAIRE.name().equals(s.getMode()) && !s.getBase().equals(produit.getBase())) {
            alertes.add("Base de calcul différente de celle du produit ("
                    + Base.valueOf(produit.getBase()).libelle.toLowerCase() + ").");
        }
        if (Mode.ANNUITE.name().equals(s.getMode()) && s.getJoursDiffere() > 0) {
            alertes.add("Échéance constante avec différé : les intérêts du différé sont ajoutés à la première échéance. "
                    + "Cette règle n'a pas été vérifiée sur un plan réel de SAF.");
        }
        return avecFrais(s.toBuilder()
                .typeCredit(produit.getCode())
                .libelleProduit(produit.getLibelle())
                .alertes(alertes)
                .build(), produit.getCode());
    }

    /** Ajoute les frais retenus à l'ouverture, ce que le membre reçoit et le coût total du crédit. */
    private static SimulationCreditDto avecFrais(SimulationCreditDto s, Long typeCredit) {
        List<SimulationCreditDto.Frais> frais = SimulateurBareme.fraisPour(typeCredit, s.getMontant());
        BigDecimal total = frais.stream().map(SimulationCreditDto.Frais::getMontant)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return s.toBuilder()
                .frais(frais)
                .totalFrais(total)
                .montantNet(s.getMontant().subtract(total))
                .coutTotal(s.getTotalInterets().add(total))
                .build();
    }

    // ===================================================================================== public

    /** Les types de crédit présentés sur la page publique et les rythmes de remboursement proposés. */
    public Map<String, Object> referentielPublic() {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("produits", SimulateurBareme.fiches().stream().map(f -> ProduitPublicDto.builder()
                .code(f.code())
                .libelle(f.libellePublic())
                .tauxMensuel(f.tauxAnnuel().divide(DOUZE, 2, java.math.RoundingMode.HALF_UP).stripTrailingZeros())
                .mode(f.mode().name())
                .dureeMaxMois(f.dureeMaxMois())
                .frais(SimulateurBareme.fraisEnClair(f))
                .build()).toList());
        ref.put("rythmes", RYTHMES_PUBLICS.stream()
                .map(p -> Map.of("code", p.name(), "mois", p.mois)).toList());
        return ref;
    }

    /**
     * La simulation de la page publique. Le visiteur ne fournit que le type, le montant, la durée,
     * le différé, le rythme et la date : taux, mode et base viennent de la fiche du produit, et
     * rien de ce qu'il envoie ne peut les changer. Ni SAF ni la base de digi ne sont lus.
     */
    public SimulationCreditDto simulerPublic(SimulationPubliqueRequest req) {
        if (req == null || req.getTypeCredit() == null) {
            throw new ApiException("Choisissez un type de crédit");
        }
        SimulateurBareme.Fiche f = SimulateurBareme.fiche(req.getTypeCredit());
        if (f == null) {
            throw new ApiException("Ce type de crédit n'est pas proposé à la simulation");
        }
        if (req.getMontant() == null || req.getMontant().compareTo(BigDecimal.ONE) < 0) {
            throw new ApiException("Indiquez le montant que vous souhaitez emprunter");
        }
        if (req.getMontant().compareTo(MONTANT_TECHNIQUE_MAX) > 0) {
            throw new ApiException("Ce montant est trop grand pour être simulé ici : adressez-vous à un point de service");
        }
        if (req.getDureeMois() == null || req.getDureeMois() < 1 || req.getDureeMois() > f.dureeMaxMois()) {
            throw new ApiException("Pour ce crédit, la durée va de 1 à " + f.dureeMaxMois() + " mois");
        }
        int differe = req.getDiffereMois() == null ? 0 : req.getDiffereMois();
        if (differe < 0 || differe >= req.getDureeMois()) {
            throw new ApiException("Le différé doit être plus court que la durée totale du crédit");
        }
        Periodicite rythme;
        try {
            rythme = Periodicite.de(req.getRythme());
        } catch (ValidationException e) {
            throw new ApiException("Rythme de remboursement inconnu");
        }
        if (!RYTHMES_PUBLICS.contains(rythme)) {
            throw new ApiException("Rythme de remboursement inconnu");
        }
        if ((req.getDureeMois() - differe) % rythme.mois != 0) {
            throw new ApiException("Avec ce rythme de remboursement, la durée hors différé doit être un multiple de "
                    + rythme.mois + " mois");
        }
        LocalDate aujourdhui = LocalDate.now();
        LocalDate miseEnPlace = req.getMiseEnPlace() == null ? aujourdhui : req.getMiseEnPlace();
        if (miseEnPlace.isBefore(aujourdhui.minusDays(1)) || miseEnPlace.isAfter(aujourdhui.plusYears(1))) {
            throw new ApiException("La date de mise en place doit être comprise entre aujourd'hui et dans un an");
        }
        try {
            SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                    req.getMontant().setScale(0, java.math.RoundingMode.DOWN), f.tauxAnnuel(), req.getDureeMois(),
                    differe, rythme, miseEnPlace, null, f.base(), f.mode(), f.agricole()));
            // Les repères de saisie SAF et les alertes sont des outils du personnel
            return avecFrais(s.toBuilder()
                    .typeCredit(f.code())
                    .libelleProduit(f.libellePublic())
                    .reperesSaf(null)
                    .alertes(List.of())
                    .build(), f.code());
        } catch (ValidationException e) {
            throw new ApiException(e.getMessage());
        }
    }

    private static String gnf(BigDecimal montant) {
        DecimalFormatSymbols symboles = new DecimalFormatSymbols(Locale.FRANCE);
        symboles.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0", symboles).format(montant) + " GNF";
    }

    private User exigerProfil(String uuid) {
        User user = userClient.getUserByUuid(uuid);
        String role = user == null ? null : user.getRole();
        boolean manager = "MANAGER".equals(role) && user.getService() != null
                && SERVICES_MANAGER.stream().anyMatch(s -> s.equalsIgnoreCase(user.getService().trim()));
        if (role == null || !(manager || ROLES.contains(role))) {
            throw new ApiException("Le simulateur de crédit est réservé aux agents d'accueil, aux agents de crédit, "
                    + "aux directeurs d'agence, aux délégués régionaux et à la Direction de l'exploitation");
        }
        return user;
    }
}
