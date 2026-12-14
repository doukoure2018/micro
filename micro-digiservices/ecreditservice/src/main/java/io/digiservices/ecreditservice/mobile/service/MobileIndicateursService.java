package io.digiservices.ecreditservice.mobile.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.CorrectionsDuPointDeService;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.FicheAReprendre;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.Indicateurs;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.MembresDuPortefeuille;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.SemainePrecedente;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.Societariat;
import io.digiservices.ecreditservice.mobile.repository.MobileIndicateursRepository;
import io.digiservices.ecreditservice.repository.CorrectionLotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Les indicateurs de l'agent que son téléphone ne sait pas calculer : le portefeuille d'il y a
 * une semaine (photo de 08h40 par agent) et le sociétariat (lots de corrections de son point de
 * service, classes de confiance de ses membres).
 *
 * <p>Chaque bloc est lu à part : une lecture qui échoue rend un bloc nul, jamais une erreur qui
 * emporterait les autres. L'écran dit alors « indisponible » au lieu d'un zéro.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MobileIndicateursService {

    /** Les fiches qui demandent l'agent, dans l'ordre où il doit les reprendre. */
    private static final List<String> ORDRE_A_REPRENDRE = List.of("REJETEE", "A_CORRIGER", "A_VALIDER");
    private static final int FICHES_A_REPRENDRE = 5;

    private final UserClient userClient;
    private final MobileIndicateursRepository repository;
    private final CorrectionLotRepository corrections;

    public Indicateurs indicateurs(String uuid) {
        User user = userClient.getUserByUuid(uuid);
        if (user == null) {
            throw new ApiException("Utilisateur non identifie");
        }
        // Le directeur d'agence synchronise aussi : il ne porte pas de portefeuille, sa reponse
        // est vide plutot qu'une erreur qui remplirait les journaux a chaque synchronisation.
        if (!"AGENT_CREDIT".equals(String.valueOf(user.getRole()))) {
            return new Indicateurs(null, new Societariat(null, null), OffsetDateTime.now(ZoneOffset.UTC));
        }
        Long userId = user.getUserId();
        return new Indicateurs(
                lire("semaine precedente", () -> semainePrecedente(userId)),
                new Societariat(
                        lire("corrections", () -> corrections(user)),
                        lire("membres", () -> membres(userId))),
                OffsetDateTime.now(ZoneOffset.UTC));
    }

    SemainePrecedente semainePrecedente(Long userId) {
        return repository.semainePrecedente(userId).map(r -> new SemainePrecedente(
                date(r.get("date")),
                entier(r.get("nbCredits")),
                decimal(r.get("encours")),
                entier(r.get("nbEnRetard")),
                decimal(r.get("encoursRetard")),
                decimal(r.get("encoursPar30")),
                entier(r.get("nbPar30")),
                decimal(r.get("encoursPar90")),
                entier(r.get("nbPar90")))).orElse(null);
    }

    /**
     * Les fiches des lots ouverts de son point de service. L'état est celui que lit l'écran web
     * « Corrections à faire » ({@code CorrectionLotRepository.ETAT}) : rien n'est recopié.
     */
    CorrectionsDuPointDeService corrections(User user) {
        String codePs = corrections.codeDuPointDeService(user.getPointventeId());
        if (codePs == null || codePs.isBlank()) {
            return null;
        }
        List<Map<String, Object>> fiches = corrections.fiches(null, codePs, true);
        if (fiches.isEmpty()) {
            return new CorrectionsDuPointDeService(codePs, null, null, 0, 0, 0, 0, 0, 0, List.of());
        }
        LocalDate ilYASeptJours = LocalDate.now().minusDays(7);
        int terminees = 0, aCorriger = 0, aValider = 0, rejetees = 0, valideesSemaine = 0;
        LocalDate importeLe = null;
        for (Map<String, Object> f : fiches) {
            String etat = String.valueOf(f.get("etat"));
            switch (etat) {
                case "VALIDEE", "ECARTEE" -> terminees++;
                case "A_VALIDER" -> aValider++;
                case "REJETEE" -> rejetees++;
                default -> aCorriger++;
            }
            LocalDate fin = date(f.get("dateFin"));
            if ("VALIDEE".equals(etat) && fin != null && !fin.isBefore(ilYASeptJours)) {
                valideesSemaine++;
            }
            LocalDate importe = date(f.get("dateImport"));
            if (importe != null && (importeLe == null || importe.isBefore(importeLe))) {
                importeLe = importe;
            }
        }
        Long moi = user.getUserId();
        List<FicheAReprendre> aReprendre = fiches.stream()
                .filter(f -> ORDRE_A_REPRENDRE.contains(String.valueOf(f.get("etat"))))
                .sorted(Comparator.comparingInt(f -> ORDRE_A_REPRENDRE.indexOf(String.valueOf(f.get("etat")))))
                .limit(FICHES_A_REPRENDRE)
                .map(f -> new FicheAReprendre(
                        (String) f.get("codCliente"),
                        (String) f.get("nomMembre"),
                        String.valueOf(f.get("etat")),
                        (String) f.get("anomalies"),
                        f.get("saisiParUserId") instanceof Number n && Objects.equals(n.longValue(), moi)))
                .toList();
        Integer jours = importeLe == null ? null
                : (int) java.time.temporal.ChronoUnit.DAYS.between(importeLe, LocalDate.now());
        return new CorrectionsDuPointDeService(codePs, importeLe, jours, fiches.size(), terminees,
                aCorriger, aValider, rejetees, valideesSemaine, aReprendre);
    }

    /** Les membres de ses crédits, par dernière classe de confiance, et ceux qui ont perdu une classe en sept jours. */
    MembresDuPortefeuille membres(Long userId) {
        List<Map<String, Object>> lignes = repository.classesDesMembres(userId);
        Map<String, Integer> parClasse = new LinkedHashMap<>();
        for (String c : List.of("A", "B", "C", "D", "E", "N")) {
            parClasse.put(c, 0);
        }
        int degrades = 0;
        for (Map<String, Object> l : lignes) {
            String classe = l.get("classe") == null ? "N" : String.valueOf(l.get("classe"));
            parClasse.merge(parClasse.containsKey(classe) ? classe : "N", 1, Integer::sum);
            if (aPerduUneClasse((String) l.get("classeAvant"), classe)) {
                degrades++;
            }
        }
        return new MembresDuPortefeuille(lignes.size(), parClasse, degrades);
    }

    /** A est la meilleure, E la pire ; N (non noté) ne se compare à rien. */
    static boolean aPerduUneClasse(String avant, String maintenant) {
        if (avant == null || maintenant == null || "N".equals(avant) || "N".equals(maintenant)) {
            return false;
        }
        return maintenant.compareTo(avant) > 0;
    }

    private static <T> T lire(String quoi, Supplier<T> lecture) {
        try {
            return lecture.get();
        } catch (RuntimeException e) {
            log.warn("[MOBILE INDICATEURS] {} illisible : {}", quoi, e.getMessage());
            return null;
        }
    }

    private static int entier(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    private static BigDecimal decimal(Object o) {
        if (o == null) return null;
        return o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
    }

    static LocalDate date(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof Timestamp t) return t.toLocalDateTime().toLocalDate();
        if (o instanceof OffsetDateTime t) return t.toLocalDate();
        if (o instanceof LocalDateTime t) return t.toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }
}
