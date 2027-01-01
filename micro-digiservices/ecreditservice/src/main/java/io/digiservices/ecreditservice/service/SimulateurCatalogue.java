package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingClient;
import io.digiservices.clients.domain.TypeCreditDto;
import io.digiservices.ecreditservice.dto.ProduitSimulateurDto;
import io.digiservices.ecreditservice.utils.SimulateurBareme;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Base;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Mode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Les types de crédit de SAF ouverts au simulateur, lus dans {@code PR.PR_TIPO_CREDITO} par
 * ebanking et gardés en mémoire.
 *
 * <p>La liste des types est un réglage ({@code ecredit.simulateur.types-credit}) : par défaut
 * les huit types qui portent 90 % des crédits ouverts depuis 2025. On n'y met qu'un produit dont
 * les plans réels ont été rejoués, parce qu'un simulateur qui annonce une échéance que SAF ne
 * produira pas fait plus de mal que pas de simulateur.</p>
 *
 * <p>SAF peut être injoignable (clôture du soir, tunnel bancaire) : on garde alors la dernière
 * liste connue, et on ne réessaie pas à chaque appel.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SimulateurCatalogue {

    private static final String COD_EMPRESA = "00000";
    private static final Duration DELAI_NOUVEL_ESSAI = Duration.ofMinutes(5);

    private final EbankingClient ebankingClient;

    @Value("${ecredit.simulateur.types-credit:3,33,2,10,6,8,58,28,5}")
    private String typesCredit;

    /** CAS et CAS-R : règle de dates du 18/09/2026. */
    @Value("${ecredit.simulateur.types-agricoles:2,10}")
    private String typesAgricoles;

    @Value("${ecredit.simulateur.cache-heures:12}")
    private long cacheHeures;

    private volatile Map<Long, ProduitSimulateurDto> produits = Map.of();
    private volatile Instant chargeLe = Instant.EPOCH;
    private volatile Instant dernierEssai = Instant.EPOCH;

    public List<ProduitSimulateurDto> produits() {
        rafraichirSiBesoin();
        return List.copyOf(produits.values());
    }

    public ProduitSimulateurDto produit(Long code) {
        if (code == null) {
            return null;
        }
        rafraichirSiBesoin();
        return produits.get(code);
    }

    private void rafraichirSiBesoin() {
        Instant maintenant = Instant.now();
        boolean frais = Duration.between(chargeLe, maintenant).toHours() < cacheHeures && !produits.isEmpty();
        if (frais || Duration.between(dernierEssai, maintenant).compareTo(DELAI_NOUVEL_ESSAI) < 0) {
            return;
        }
        synchronized (this) {
            if (Duration.between(dernierEssai, Instant.now()).compareTo(DELAI_NOUVEL_ESSAI) < 0) {
                return;
            }
            dernierEssai = Instant.now();
            List<Long> agricoles = codes(typesAgricoles);
            Map<Long, ProduitSimulateurDto> lus = new LinkedHashMap<>();
            int echecs = 0;
            for (Long code : codes(typesCredit)) {
                try {
                    TypeCreditDto type = ebankingClient.getTypeCredito(COD_EMPRESA, code);
                    if (type != null) {
                        lus.put(code, versProduit(code, type, agricoles.contains(code)));
                    }
                } catch (Exception e) {
                    echecs++;
                    log.warn("Simulateur : type de credit {} illisible dans SAF ({})", code, e.getMessage());
                    // On garde l'ancienne fiche du produit plutot que de le faire disparaitre
                    ProduitSimulateurDto ancien = produits.get(code);
                    if (ancien != null) {
                        lus.put(code, ancien);
                    }
                }
            }
            if (!lus.isEmpty()) {
                produits = lus;
                if (echecs == 0) {
                    chargeLe = Instant.now();
                }
            }
        }
    }

    private static ProduitSimulateurDto versProduit(Long code, TypeCreditDto t, boolean agricole) {
        String libelle = t.getDES_TIP_CREDITO() == null ? "" : t.getDES_TIP_CREDITO().trim();
        Long calendrier = t.getTIP_CALENDARIO();
        String cuota = t.getTIP_CUOTA() == null ? "" : t.getTIP_CUOTA().trim();
        return ProduitSimulateurDto.builder()
                .code(code)
                .libelle(libelle.isEmpty() ? "Type " + code : libelle)
                .tauxAnnuel(positif(t.getTASA_INTERES()))
                // Calendrier 1 = jours reels / 365 ; tout le reste (2 a 95 %) = 30/360
                .base((calendrier != null && calendrier == 1L ? Base.REEL_365 : Base.FORFAIT_360).name())
                // Le type d'echeance du catalogue, sauf quand l'Operationnel l'a declare faux (58)
                .mode((SimulateurBareme.modeImpose(code) != null ? SimulateurBareme.modeImpose(code)
                        : Mode.deTipCuota(cuota)).name())
                .montantMin(positif(t.getMON_MIN()))
                .montantMax(positif(t.getMON_MAX()))
                .dureeMaxJours(t.getPLAZO_MAX() != null && t.getPLAZO_MAX() > 0 ? t.getPLAZO_MAX() : null)
                .agricole(agricole)
                .build();
    }

    private static BigDecimal positif(Long valeur) {
        return valeur != null && valeur > 0 ? BigDecimal.valueOf(valeur) : null;
    }

    private static List<Long> codes(String liste) {
        List<Long> codes = new ArrayList<>();
        if (liste == null) {
            return codes;
        }
        Arrays.stream(liste.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .forEach(s -> {
                    try {
                        codes.add(Long.valueOf(s));
                    } catch (NumberFormatException e) {
                        log.warn("Simulateur : code de type de credit ignore dans le reglage : '{}'", s);
                    }
                });
        return codes;
    }
}
