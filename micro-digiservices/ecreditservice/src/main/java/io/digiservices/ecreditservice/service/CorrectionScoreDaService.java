package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import io.digiservices.clients.portefeuille.MembresAnomalieReleveDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.CorrectionLotRepository;
import io.digiservices.ecreditservice.repository.CorrectionScoreDaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Le score des directeurs d'agence sur les corrections (V239, proposition du 11/12/2026).
 *
 * <p>Chaque nuit : (1) la photo du stock d'anomalies, point de service SAF par point de service,
 * lue sur la sauvegarde et jugee par les regles de l'alerte « membres en anomalie » ; (2) le
 * calcul du score de chaque agence sur la periode glissante, enregistre par jour. La lecture
 * sert l'ecran « Suivi des corrections », la page d'import du DA, l'export et le courriel du
 * lundi.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CorrectionScoreDaService {

    private final CorrectionScoreDaRepository repository;
    private final CorrectionLotRepository lots;
    private final MembreAnomalieService anomalies;
    private final EbankingPortefeuilleClient portefeuilleClient;
    private final UserClient userClient;

    private final AtomicBoolean enCours = new AtomicBoolean(false);

    /** Apres la photo du matin de la sauvegarde SAF (restauree vers 3 h GMT), avant les relances de 7 h. */
    @Scheduled(cron = "${corrections.score.cron:0 20 4 * * *}", zone = "GMT")
    public void tache() {
        if (!enCours.compareAndSet(false, true)) {
            log.warn("[SCORE DA] calcul deja en cours, passage ignore");
            return;
        }
        try {
            long t0 = System.currentTimeMillis();
            Map<String, Object> photo = photographierLeStock(LocalDate.now());
            int n = calculer(LocalDate.now());
            log.info("[SCORE DA] photo {} / {} points de service ({} reportes ; {} membres, {} en anomalie), {} agences notees en {} ms",
                    photo.get("reussis"), photo.get("total"), photo.get("reportes"), photo.get("membres"), photo.get("anomalies"), n,
                    System.currentTimeMillis() - t0);
        } catch (Exception e) {
            log.error("[SCORE DA] echec du passage nocturne", e);
        } finally {
            enCours.set(false);
        }
    }

    // ==================== La photo du stock ====================

    /**
     * Un appel SAF par point de service, le verdict de l'alerte sur chaque membre, une ligne par
     * point de service. Un point de service en echec est journalise et n'arrete pas les autres.
     */
    public Map<String, Object> photographierLeStock(LocalDate jour) {
        List<Map<String, Object>> points = repository.pointsDeService();
        int reussis = 0, reportes = 0, membres = 0, enAnomalie = 0;
        for (Map<String, Object> ps : points) {
            String code = String.valueOf(ps.get("code"));
            try {
                MembresAnomalieReleveDto lu = portefeuilleClient.getMembresAnomalieParAgence(code);
                List<MembreAnomalieDto> liste = lu == null || lu.getMembres() == null ? List.of() : lu.getMembres();
                Map<String, Integer> parCritere = new TreeMap<>();
                int anomalies = 0;
                for (MembreAnomalieDto m : liste) {
                    List<String> codes = this.anomalies.anomaliesDe(m);
                    if (!codes.isEmpty()) {
                        anomalies++;
                        for (String c : codes) {
                            parCritere.merge(c, 1, Integer::sum);
                        }
                    }
                }
                LocalDateTime copie = lu == null || lu.getDateCopie() == null || lu.getDateCopie().isBlank()
                        ? null : LocalDateTime.parse(lu.getDateCopie());
                repository.enregistrerStock(jour, code, liste.size(), anomalies, json(parCritere), copie);
                reussis++;
                membres += liste.size();
                enAnomalie += anomalies;
            } catch (Exception e) {
                int reporte = repository.reporterDernierePhoto(jour, code);
                reportes += reporte;
                log.warn("[SCORE DA] photo du point de service {} impossible ({}) : {}", code,
                        reporte > 0 ? "derniere photo reportee" : "aucune photo a reporter", e.getMessage());
            }
        }
        Map<String, Object> bilan = new LinkedHashMap<>();
        bilan.put("total", points.size());
        bilan.put("reussis", reussis);
        bilan.put("reportes", reportes);
        bilan.put("membres", membres);
        bilan.put("anomalies", enAnomalie);
        return bilan;
    }

    static String json(Map<String, Integer> parCritere) {
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, Integer> e : parCritere.entrySet()) {
            if (sb.length() > 1) {
                sb.append(',');
            }
            sb.append('"').append(e.getKey().replace("\"", "")).append("\":").append(e.getValue());
        }
        return sb.append('}').toString();
    }

    // ==================== Le calcul ====================

    /** Le score de chaque agence qui a des points de service, pour ce jour ; rend le nombre de lignes. */
    public int calculer(LocalDate jour) {
        Map<String, Object> p = lots.parametres();
        LocalDate debut = jour.minusDays(Math.max(1, CorrectionScoreDaCalcul.entier(p.get("scorePeriodeJours"))));
        int reactiviteJours = (int) Math.max(0, CorrectionScoreDaCalcul.entier(p.get("scoreReactiviteJours")));
        Map<Long, Map<String, Object>> stocks = new LinkedHashMap<>();
        for (Map<String, Object> s : repository.stockParAgence(debut)) {
            stocks.put(((Number) s.get("agenceId")).longValue(), s);
        }
        int n = 0;
        for (Map<String, Object> stat : repository.statistiquesLots(debut, reactiviteJours)) {
            Map<String, Object> l = new LinkedHashMap<>(stat);
            Long agenceId = ((Number) l.get("agenceId")).longValue();
            Map<String, Object> stock = stocks.get(agenceId);
            l.put("periodeDebut", debut);
            l.put("stockJour", stock == null ? null : stock.get("stockJour"));
            l.put("stockReference", stock == null ? null : stock.get("stockReference"));
            l.put("stockActuel", stock == null ? null : stock.get("stockActuel"));
            if (l.get("daNom") == null) {
                List<Map<String, Object>> das = lots.responsables("DA", agenceId, null);
                l.put("daNom", das.isEmpty() ? null : das.get(0).get("nom"));
            }
            CorrectionScoreDaCalcul.calculer(l, p);
            repository.enregistrerScore(jour, l);
            n++;
        }
        return n;
    }

    // ==================== La lecture ====================

    /** Les scores du dernier calcul dans un perimetre (delegation, agence, ou tout le reseau). */
    public Map<String, Object> scores(Long delegationId, Long agenceId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("jour", repository.dernierJour());
        r.put("lignes", repository.scores(delegationId, agenceId));
        return r;
    }

    /** La ligne d'une agence, ou nul. */
    public Map<String, Object> scoreDeLAgence(Long agenceId) {
        List<Map<String, Object>> l = repository.scores(null, agenceId);
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * DSIG : relance le calcul. La photo SAF (185 appels, plusieurs minutes) ne repart que si
     * aucune n'a ete prise aujourd'hui ; elle tourne en arriere-plan et le calcul la suit.
     */
    public Map<String, Object> recalculer(String uuid) {
        User user = userClient.getUserByUuid(uuid);
        boolean dsig = user != null && ("SUPER_ADMIN".equals(user.getRole())
                || ("MANAGER".equals(user.getRole()) && "DSIG".equalsIgnoreCase(user.getService())));
        if (!dsig) {
            throw new ApiException("Le recalcul du score des DA est réservé à la DSIG");
        }
        if (!enCours.compareAndSet(false, true)) {
            throw new ApiException("Un calcul est déjà en cours : réessayez dans quelques minutes");
        }
        LocalDate jour = LocalDate.now();
        boolean photoAFaire = repository.pointsPhotographies(jour) == 0;
        Map<String, Object> r = new LinkedHashMap<>();
        if (photoAFaire) {
            Thread t = new Thread(() -> {
                try {
                    Map<String, Object> photo = photographierLeStock(jour);
                    int n = calculer(jour);
                    log.info("[SCORE DA] recalcul DSIG : photo {} / {} points de service, {} agences notees",
                            photo.get("reussis"), photo.get("total"), n);
                } catch (Exception e) {
                    log.error("[SCORE DA] recalcul DSIG en echec", e);
                } finally {
                    enCours.set(false);
                }
            }, "score-da-recalcul");
            t.setDaemon(true);
            t.start();
            r.put("lance", true);
            r.put("resume", "Photo SAF du stock lancée en arrière-plan (un appel par point de service) ; le score sera recalculé à la fin, dans quelques minutes.");
        } else {
            try {
                int n = calculer(jour);
                r.put("lance", false);
                r.put("resume", n + " agence(s) recalculée(s) sur la photo SAF du jour.");
            } finally {
                enCours.set(false);
            }
        }
        return r;
    }
}
