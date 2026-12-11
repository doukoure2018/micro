package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import io.digiservices.clients.portefeuille.MembresAnomalieReleveDto;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.VerificationMembreDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.notification.NotificationMobile;
import io.digiservices.ecreditservice.notification.NotificationMobile.APublier;
import io.digiservices.ecreditservice.notification.NotificationMobileService;
import io.digiservices.ecreditservice.repository.CorrectionLotRepository;
import io.digiservices.ecreditservice.utils.CorrectionLotFichier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Les lots de corrections (V230, DSIG 02/12/2026) : le DA importe la liste des personnes
 * physiques a corriger, chaque fiche part au point de service du membre, et la hierarchie suit
 * l'avancement jusqu'a la validation dans SAF.
 *
 * <p>Regles arretees le 02/12/2026 : un lot a la fois par agence ; un lot est termine quand
 * chaque fiche est validee dans SAF ou ecartee avec motif par le DA ; 1 000 fiches au plus par
 * lot ; une fiche d'un lot est validee par une autre personne que celle qui l'a saisie.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CorrectionLotService {

    public static final String RUBRIQUE_IMPORT = "CORRECTIONS_IMPORT";
    public static final String RUBRIQUE_SUIVI = "CORRECTIONS_SUIVI";

    /** Au-dela, les numeros restants sont acceptes sous reserve plutot que de faire attendre le DA. */
    private static final int BUDGET_SAF_SECONDES = 75;
    private static final long CACHE_SAF_MS = 20 * 60 * 1000L;

    private final CorrectionLotRepository repository;
    private final MembreSafService membres;
    private final UserClient userClient;
    private final HabilitationService habilitations;
    private final PerimetreCorrectionService perimetres;
    private final NotificationMobileService notifications;
    private final EbankingPortefeuilleClient portefeuilleClient;
    private final CorrectionScoreDaService scores;

    /** Les memes criteres et le meme age limite que l'alerte quotidienne des membres en anomalie. */
    @Value("${membre.anomalie.criteres:" + MembreAnomalieVerdict.CRITERES_PAR_DEFAUT + "}")
    private String criteres;

    @Value("${membre.anomalie.age-max:93}")
    private int ageMax;

    @Value("${corrections.lots.controle-saf.actif:true}")
    private boolean controleSafActif;

    /** Verifications SAF gardees vingt minutes : l'analyse puis la confirmation relisent le meme fichier. */
    private final Map<String, Object[]> cacheSaf = new ConcurrentHashMap<>();

    // ==================== Ce que rend l'analyse d'un fichier ====================

    public record Acceptee(String codCliente, String codePs, String pointVente, String nom, String observation,
                           boolean safVerifie, boolean correctionEnCours, List<String> anomalies, boolean reprise,
                           LocalDate corrigeLe) {
    }

    public record Refusee(int ligne, String valeur, String motif) {
    }

    /**
     * @param nbConformes   membres du fichier que SAF montre sans anomalie, donc ecartes
     * @param controleSaf   vrai quand chaque membre a ete juge sur sa fiche SAF, faux en repli sur le fichier
     * @param avertissement ce que le DA doit savoir avant de confirmer (fichier non filtre, SAF injoignable)
     */
    public record Rapport(String nomFichier, int nbLignes, int nbDoublons, List<Acceptee> acceptees,
                          List<Refusee> refusees, int plafond, String blocage,
                          int nbConformes, boolean controleSaf, String avertissement) {
        public boolean importable() {
            return blocage == null && !acceptees.isEmpty();
        }
    }

    // ==================== L'import (DA) ====================

    private User da(String uuid) {
        habilitations.exiger(uuid, RUBRIQUE_IMPORT);
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !"DA".equals(user.getRole())) {
            throw new ApiException("L'import des corrections est réservé au directeur d'agence");
        }
        if (user.getAgenceId() == null) {
            throw new ApiException("Votre compte n'est rattaché à aucune agence — contactez l'administrateur");
        }
        return user;
    }

    /** Ce que le DA voit en ouvrant l'ecran : son lot en cours, ses lots passes, et s'il peut importer. */
    public Map<String, Object> monLot(String uuid) {
        User user = da(uuid);
        repository.synchroniser();
        Map<String, Object> parametres = repository.parametres();
        Map<String, Object> lot = repository.lotOuvert(user.getAgenceId());
        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("lot", lot);
        resultat.put("peutImporter", lot == null);
        resultat.put("plafond", parametres.get("plafondLot"));
        resultat.put("historique", repository.lotsDeLAgence(user.getAgenceId(), 12));
        resultat.put("motifsEcart", repository.motifsEcart());
        resultat.put("scoreDa", scores.scoreDeLAgence(user.getAgenceId()));
        if (lot != null) {
            List<Map<String, Object>> parPs = lignes(repository.suivi("PS", null, user.getAgenceId(), false, 0), parametres);
            resultat.put("parPointDeService", parPs);
            resultat.put("total", total(parPs, parametres));
            resultat.put("blocage", messageBlocage(parPs));
        }
        return resultat;
    }

    /** « 137 fiches restent a traiter sur 500, dont 92 a SAMAYAH » : pourquoi l'import est ferme. */
    static String messageBlocage(List<Map<String, Object>> parPs) {
        long importees = 0, restantes = 0, pire = 0;
        String ou = null;
        for (Map<String, Object> l : parPs) {
            long r = entier(l.get("restantes"));
            importees += entier(l.get("importees"));
            restantes += r;
            if (r > pire) {
                pire = r;
                ou = String.valueOf(l.get("libelle"));
            }
        }
        if (restantes == 0) {
            return null;
        }
        return restantes + " fiche(s) restent à traiter sur " + importees
                + (ou == null || pire == restantes ? "" : ", dont " + pire + " à " + ou)
                + " : le prochain import s'ouvrira quand elles seront toutes validées dans SAF ou écartées avec motif.";
    }

    /** Lit le fichier et juge chaque ligne, sans rien enregistrer. */
    public Rapport analyser(String uuid, String nomFichier, InputStream flux) {
        User user = da(uuid);
        return analyser(user, nomFichier, flux);
    }

    private Rapport analyser(User user, String nomFichier, InputStream flux) {
        List<CorrectionLotFichier.Ligne> lues;
        try {
            lues = CorrectionLotFichier.lire(flux);
        } catch (IllegalArgumentException e) {
            throw new ApiException(e.getMessage());
        }
        if (lues.isEmpty()) {
            throw new ApiException("Le fichier ne contient aucun numéro de membre");
        }
        Map<String, String> ps = repository.pointsDeServiceDeLAgence(user.getAgenceId());
        int plafond = (int) entier(repository.parametres().get("plafondLot"));

        List<Refusee> refusees = new ArrayList<>();
        Map<String, CorrectionLotFichier.Ligne> retenues = new LinkedHashMap<>();
        int doublons = 0;
        for (CorrectionLotFichier.Ligne l : lues) {
            String numero = CorrectionLotFichier.normaliser(l.membre());
            String refus = refusDeForme(numero, ps.keySet());
            if (refus != null) {
                refusees.add(new Refusee(l.numero(), l.membre(), refus));
            } else if (retenues.putIfAbsent(numero, l) != null) {
                doublons++;
            }
        }

        Map<String, VerificationMembreDto> saf = verifierDansSaf(retenues.keySet());
        Set<String> enCours = new LinkedHashSet<>(repository.correctionsEnCours(retenues.keySet()));
        Map<String, LocalDate> dejaValidees = repository.dejaValidees(retenues.keySet());
        // 06/12/2026 : le fichier n'est plus cru sur parole. Chaque membre est juge sur sa fiche SAF,
        // avec les criteres de la BI ; un DA qui oublie le filtre « au moins un critere en anomalie »
        // n'envoie plus de fiches conformes aux agents.
        Map<String, MembreAnomalieDto> fichesSaf = fichesSaf(retenues.keySet());
        Set<String> actifs = criteresActifs();
        int conformes = 0, juges = 0;
        List<Acceptee> acceptees = new ArrayList<>();
        for (Map.Entry<String, CorrectionLotFichier.Ligne> e : retenues.entrySet()) {
            String numero = e.getKey();
            CorrectionLotFichier.Ligne brute = e.getValue();
            boolean reprise = dejaValidees.containsKey(numero);
            MembreAnomalieDto ficheSaf = fichesSaf == null ? null : fichesSaf.get(numero);
            if (ficheSaf != null) {
                juges++;
                List<String> vues = MembreAnomalieVerdict.anomalies(ficheSaf, actifs, ageMax);
                if (vues.isEmpty()) {
                    conformes++;
                    refusees.add(new Refusee(brute.numero(), brute.membre(), refusConforme(reprise ? dejaValidees.get(numero) : null)));
                    continue;
                }
                brute = new CorrectionLotFichier.Ligne(brute.numero(), brute.membre(), brute.nom(), null, vues);
            }
            CorrectionLotFichier.Ligne l = brute;
            // V231 : deja corrige mais encore en anomalie dans le fichier = une reprise, pas un refus.
            if (reprise && (l.anomalies() == null || l.anomalies().isEmpty())) {
                refusees.add(new Refusee(l.numero(), l.membre(),
                        refusDejaCorrige(dejaValidees.get(numero), l.anomalies() != null)));
                continue;
            }
            VerificationMembreDto v = saf.get(numero);
            if (v != null && VerificationMembreDto.INCONNU.equals(v.getEtat())) {
                refusees.add(new Refusee(l.numero(), l.membre(), "Membre inconnu de SAF"));
                continue;
            }
            boolean verifie = v != null && VerificationMembreDto.TROUVE.equals(v.getEtat());
            String codePs = numero.substring(0, 3);
            acceptees.add(new Acceptee(numero, codePs, ps.get(codePs),
                    verifie && v.getNomClient() != null && !v.getNomClient().isBlank() ? v.getNomClient().trim() : l.nom(),
                    observation(l.observation(), l.anomalies()), verifie, enCours.contains(numero),
                    l.anomalies() == null ? List.of() : l.anomalies(), reprise, reprise ? dejaValidees.get(numero) : null));
        }
        refusees.sort((a, b) -> Integer.compare(a.ligne(), b.ligne()));

        String blocage = null;
        Map<String, Object> ouvert = repository.lotOuvert(user.getAgenceId());
        if (ouvert != null) {
            blocage = "Un lot est déjà en cours pour votre agence (importé le "
                    + String.valueOf(ouvert.get("dateImport")).substring(0, 10) + ") : terminez-le avant d'importer.";
        } else if (acceptees.size() > plafond) {
            blocage = "Le fichier porte " + acceptees.size() + " fiches acceptées : un lot est limité à "
                    + plafond + " fiches. Scindez le fichier.";
        } else if (acceptees.isEmpty()) {
            blocage = "Aucune ligne du fichier n'est acceptée.";
        }
        return new Rapport(nomFichier, lues.size(), doublons, acceptees, refusees, plafond, blocage,
                conformes, fichesSaf != null, avertissement(fichesSaf != null, juges, conformes));
    }

    /** Le motif d'ecart d'un membre que SAF montre sans anomalie. */
    static String refusConforme(LocalDate corrigeLe) {
        return "Membre conforme dans SAF : aucune anomalie à corriger" + (corrigeLe == null ? ""
                : " (corrigé et validé le " + corrigeLe.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ")");
    }

    /** Ce que le DA doit lire avant de confirmer ; nul quand il n'y a rien a signaler. */
    static String avertissement(boolean controleSaf, int juges, int conformes) {
        if (!controleSaf) {
            return "La sauvegarde SAF n'a pas pu être lue : les anomalies sont celles que montre le fichier, sans contrôle. "
                    + "Vérifiez que le fichier est bien filtré sur « Au moins un critère en anomalie ».";
        }
        if (juges > 0 && conformes * 2 > juges) {
            return conformes + " membre(s) sur " + juges + " sont conformes dans SAF : ce fichier ne semble pas filtré sur "
                    + "« Au moins un critère en anomalie ». Ils sont écartés ; seuls les membres réellement en anomalie sont retenus.";
        }
        return null;
    }

    Set<String> criteresActifs() {
        Set<String> set = new HashSet<>();
        String brut = criteres == null || criteres.isBlank() ? MembreAnomalieVerdict.CRITERES_PAR_DEFAUT : criteres;
        for (String v : brut.toUpperCase().split(",")) {
            if (!v.isBlank()) {
                set.add(v.trim());
            }
        }
        return set;
    }

    /** Les fiches SAF de ces membres (sauvegarde), par numero ; nul si la lecture echoue : repli sur le fichier. */
    private Map<String, MembreAnomalieDto> fichesSaf(Collection<String> numeros) {
        try {
            MembresAnomalieReleveDto lu = portefeuilleClient.getMembresParCodes(new ArrayList<>(numeros));
            Map<String, MembreAnomalieDto> parNumero = new HashMap<>();
            if (lu != null && lu.getMembres() != null) {
                for (MembreAnomalieDto m : lu.getMembres()) {
                    if (m.getCodCliente() != null) {
                        parNumero.put(m.getCodCliente().trim(), m);
                    }
                }
            }
            return parNumero;
        } catch (Exception e) {
            log.warn("[LOT CORRECTIONS] fiches SAF illisibles ({} membres), repli sur le fichier : {}", numeros.size(), e.getMessage());
            return null;
        }
    }

    // ==================== Le rattrapage des lots ouverts ====================

    /** Du lundi au samedi a 10h15 GMT, apres le renouvellement de la sauvegarde SAF. */
    @Scheduled(cron = "${corrections.lots.controle-saf.cron:0 15 10 * * MON-SAT}", zone = "GMT")
    public void controleQuotidien() {
        if (!controleSafActif) {
            return;
        }
        try {
            Map<String, Object> bilan = controlerLesLotsOuverts(true);
            log.info("[LOT CORRECTIONS] controle SAF des lots ouverts : {}", bilan.get("resume"));
        } catch (Exception e) {
            log.warn("[LOT CORRECTIONS] controle SAF des lots ouverts en echec : {}", e.getMessage());
        }
    }

    /** A la demande, pour la DSIG : {@code appliquer = false} compte sans rien modifier. */
    public Map<String, Object> controlerLesLotsOuverts(String uuid, boolean appliquer) {
        if (!estDsig(userClient.getUserByUuid(uuid))) {
            throw new ApiException("Le contrôle des lots ouverts est réservé à la DSIG");
        }
        return controlerLesLotsOuverts(appliquer);
    }

    /**
     * Repasse au controle SAF les fiches « a corriger » des lots ouverts — celles qu'aucun agent n'a
     * encore saisies. Une fiche que SAF montre conforme est cloturee (motif « deja conforme ») : le
     * DA n'a pas a l'ecarter a la main. Les autres recoivent la liste exacte de leurs anomalies.
     * Une fiche deja saisie, rejetee ou validee n'est jamais touchee.
     */
    @Transactional
    public Map<String, Object> controlerLesLotsOuverts(boolean appliquer) {
        repository.synchroniser();
        List<Map<String, Object>> aCorriger = repository.fiches(null, null, true).stream()
                .filter(f -> "A_CORRIGER".equals(f.get("etat"))).toList();
        List<String> numeros = aCorriger.stream().map(f -> String.valueOf(f.get("codCliente")).trim()).distinct().toList();
        Map<String, MembreAnomalieDto> fichesSaf = numeros.isEmpty() ? Map.of() : fichesSaf(numeros);
        if (fichesSaf == null) {
            throw new ApiException("La sauvegarde SAF n'a pas pu être lue : aucun lot n'a été modifié");
        }
        Set<String> actifs = criteresActifs();
        String jour = LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        Map<String, Map<String, Object>> parPs = new java.util.TreeMap<>();
        int conformes = 0, ajustees = 0, nonLues = 0;
        for (Map<String, Object> f : aCorriger) {
            String codePs = String.valueOf(f.get("codePs"));
            Map<String, Object> ligne = parPs.computeIfAbsent(codePs, k -> {
                Map<String, Object> l = new LinkedHashMap<>();
                l.put("codePs", k);
                l.put("pointVente", f.get("pointVente"));
                l.put("aCorriger", 0);
                l.put("conformes", 0);
                return l;
            });
            ligne.merge("aCorriger", 1, (a, b) -> (Integer) a + (Integer) b);
            MembreAnomalieDto ficheSaf = fichesSaf.get(String.valueOf(f.get("codCliente")).trim());
            if (ficheSaf == null) {
                nonLues++;
                continue;
            }
            List<String> vues = MembreAnomalieVerdict.anomalies(ficheSaf, actifs, ageMax);
            Long id = nombre(f.get("id"));
            if (vues.isEmpty()) {
                conformes++;
                ligne.merge("conformes", 1, (a, b) -> (Integer) a + (Integer) b);
                if (appliquer) {
                    repository.ecarter(id, "DEJA_CONFORME", "Conforme dans SAF — contrôle automatique du " + jour, null);
                }
            } else {
                String codes = String.join(",", vues);
                if (!codes.equals(f.get("anomalies") == null ? "" : String.valueOf(f.get("anomalies")))) {
                    ajustees++;
                    if (appliquer) {
                        repository.reglerAnomalies(id, codes, observation(null, vues));
                    }
                }
            }
        }
        if (appliquer && conformes > 0) {
            repository.synchroniser();
        }
        Map<String, Object> bilan = new LinkedHashMap<>();
        bilan.put("applique", appliquer);
        bilan.put("aCorriger", aCorriger.size());
        bilan.put("conformes", conformes);
        bilan.put("ajustees", ajustees);
        bilan.put("nonLues", nonLues);
        bilan.put("parPointDeService", new ArrayList<>(parPs.values()));
        bilan.put("resume", aCorriger.size() + " fiche(s) à corriger contrôlée(s), " + conformes + " conforme(s) "
                + (appliquer ? "clôturée(s)" : "à clôturer") + ", " + ajustees + " liste(s) d'anomalies "
                + (appliquer ? "ajustée(s)" : "à ajuster") + ", " + nonLues + " absente(s) de la sauvegarde SAF");
        return bilan;
    }

    private static boolean estDsig(User user) {
        return user != null && ("SUPER_ADMIN".equals(user.getRole())
                || ("MANAGER".equals(user.getRole()) && "DSIG".equalsIgnoreCase(user.getService())));
    }

    /**
     * Un membre deja corrige et valide dans SAF ne revient dans un lot que si le fichier le montre
     * encore en anomalie (V231). Sinon il est refuse, et le refus dit depuis quand il est corrige :
     * soit le fichier ne montre plus rien a corriger, soit il ne permet pas de le savoir.
     */
    static String refusDejaCorrige(LocalDate validation, boolean fichierLisible) {
        return "Membre déjà corrigé et validé dans SAF" + (validation == null ? ""
                : " le " + validation.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")))
                + (fichierLisible ? " ; le fichier ne montre plus aucun champ vide"
                : " ; pour le reprendre, importez l'export complet de la BI, qui montre le champ resté vide");
    }

    /** Ce que l'agent lira : l'observation du fichier, ou a defaut les champs que le fichier montre vides. */
    static String observation(String duFichier, List<String> anomalies) {
        if (duFichier != null && !duFichier.isBlank()) {
            return duFichier;
        }
        String champs = CorrectionLotFichier.libelles(anomalies);
        return champs == null ? null : "À corriger : " + champs;
    }

    // ==================== Les garde-fous de la correction (V231) ====================

    /** « A NE PAS UTILISER » dans SAF : la BI lit cette activite comme un secteur non renseigne. */
    public static final String ACTIVITE_INTERDITE = "199";

    /**
     * L'activite 199 laisse le membre en anomalie « secteur d'activite » : sur l'export BI de
     * KALOUM du 03/12/2026, les 87 secteurs vides sont les 87 membres portant 199 dans SAF.
     * Elle est donc refusee a la saisie comme a la validation.
     */
    public static String refusActivite(String codActividad) {
        if (codActividad != null && ACTIVITE_INTERDITE.equals(codActividad.trim())) {
            return "L'activité économique 199 « A NE PAS UTILISER » laisse le membre en anomalie « secteur d'activité » : "
                    + "choisissez l'activité réelle du membre.";
        }
        return null;
    }

    /** Les champs que l'import a signales vides et que la correction laisse encore vides ; nul si tout est leve. */
    static String refusAnomaliesRestantes(String anomalies, boolean naissance, boolean telephone, boolean typePiece,
                                          boolean numeroPiece, boolean expiration, boolean profession) {
        if (anomalies == null || anomalies.isBlank()) {
            return null;
        }
        Set<String> codes = Set.of(anomalies.split(","));
        List<String> restants = new ArrayList<>();
        if (codes.contains("NAISSANCE") && !naissance) restants.add("NAISSANCE");
        if (codes.contains("TELEPHONE") && !telephone) restants.add("TELEPHONE");
        if (codes.contains("PIECE") && !typePiece) restants.add("PIECE");
        if (codes.contains("NUMERO_PIECE") && !numeroPiece) restants.add("NUMERO_PIECE");
        if (codes.contains("EXPIRATION") && !expiration) restants.add("EXPIRATION");
        if (codes.contains("PROFESSION") && !profession) restants.add("PROFESSION");
        if (restants.isEmpty()) {
            return null;
        }
        return "Ce membre est dans le lot de corrections de l'agence pour : " + CorrectionLotFichier.libelles(codes)
                + ". Il reste à renseigner : " + CorrectionLotFichier.libelles(restants) + ".";
    }

    /** Les anomalies signalees a l'import pour ce membre, s'il est dans un lot ouvert ; nul sinon. */
    public String anomaliesDuMembre(String codCliente) {
        Map<String, Object> fiche = repository.ficheOuverteDuMembre(codCliente);
        return fiche == null || fiche.get("anomalies") == null ? null : String.valueOf(fiche.get("anomalies"));
    }

    /** Le refus d'une correction qui ne leve pas l'anomalie, ou nul. Vaut a la saisie et a la validation. */
    public String refusDeCorrection(String codCliente, String codActividad, LocalDate naissance, String telephone,
                                    String typePiece, String numeroPiece, LocalDate expiration, String profession) {
        String refus = refusActivite(codActividad);
        if (refus != null) {
            return refus;
        }
        return refusAnomaliesRestantes(anomaliesDuMembre(codCliente), naissance != null, plein(telephone),
                plein(typePiece), plein(numeroPiece), expiration != null, plein(profession));
    }

    /**
     * Le champ de la fiche que le refus de {@link #refusDeCorrection} vise, pour que l'ecran le mette en
     * evidence : codActividad pour l'activite 199, sinon le premier champ signale vide et reste vide.
     */
    public String champDuRefus(String codCliente, String codActividad, LocalDate naissance, String telephone,
                               String typePiece, String numeroPiece, LocalDate expiration, String profession) {
        if (refusActivite(codActividad) != null) {
            return "codActividad";
        }
        return premierChampRestant(anomaliesDuMembre(codCliente), naissance != null, plein(telephone),
                plein(typePiece), plein(numeroPiece), expiration != null, plein(profession));
    }

    static String premierChampRestant(String anomalies, boolean naissance, boolean telephone, boolean typePiece,
                                      boolean numeroPiece, boolean expiration, boolean profession) {
        if (anomalies == null || anomalies.isBlank()) {
            return null;
        }
        Set<String> codes = Set.of(anomalies.split(","));
        if (codes.contains("NAISSANCE") && !naissance) return "fechNacimiento";
        if (codes.contains("TELEPHONE") && !telephone) return "telPrincipal";
        if (codes.contains("PIECE") && !typePiece) return "typePiece";
        if (codes.contains("NUMERO_PIECE") && !numeroPiece) return "numId";
        if (codes.contains("EXPIRATION") && !expiration) return "fecVencim";
        if (codes.contains("PROFESSION") && !profession) return "codProfesion";
        return null;
    }

    private static boolean plein(String v) {
        return v != null && !v.isBlank();
    }

    /** La forme du numero et son appartenance a l'agence : nul si la ligne peut continuer. */
    static String refusDeForme(String numero, Set<String> codesDeLAgence) {
        if (!numero.matches("\\d{11}")) {
            return "Le numéro de membre doit comporter 11 chiffres (" + numero.length() + " lus)";
        }
        String codePs = numero.substring(0, 3);
        if (!codesDeLAgence.contains(codePs)) {
            return "Membre d'une autre agence (point de service " + codePs + ")";
        }
        return null;
    }

    /**
     * Verifie les numeros dans SAF, huit a la fois. SAF qui ne repond pas (cloture du soir,
     * tunnel coupe) ou le budget de temps depasse : le numero est accepte sous reserve, comme a
     * la saisie d'une demande — seul un numero que SAF declare inconnu est refuse.
     */
    private Map<String, VerificationMembreDto> verifierDansSaf(Set<String> numeros) {
        Map<String, VerificationMembreDto> resultat = new ConcurrentHashMap<>();
        long maintenant = System.currentTimeMillis();
        cacheSaf.values().removeIf(v -> maintenant - (Long) v[0] > CACHE_SAF_MS);
        List<String> aVerifier = new ArrayList<>();
        for (String n : numeros) {
            Object[] connu = cacheSaf.get(n);
            if (connu != null) {
                resultat.put(n, (VerificationMembreDto) connu[1]);
            } else {
                aVerifier.add(n);
            }
        }
        if (aVerifier.isEmpty()) {
            return resultat;
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> taches = new ArrayList<>();
            for (String n : aVerifier) {
                taches.add(pool.submit(() -> {
                    VerificationMembreDto v = membres.verifier(n);
                    resultat.put(n, v);
                    // Une indisponibilite n'est pas gardee : le prochain essai doit reinterroger SAF.
                    if (!VerificationMembreDto.SAF_INDISPONIBLE.equals(v.getEtat())) {
                        cacheSaf.put(n, new Object[]{System.currentTimeMillis(), v});
                    }
                }));
            }
            pool.shutdown();
            if (!pool.awaitTermination(BUDGET_SAF_SECONDES, TimeUnit.SECONDS)) {
                log.warn("[LOT CORRECTIONS] verification SAF interrompue apres {} s : {} numero(s) sur {} verifies",
                        BUDGET_SAF_SECONDES, resultat.size(), numeros.size());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdownNow();
        }
        return resultat;
    }

    /** Confirme l'import : relit le fichier, cree le lot et previent les agents des points de service. */
    @Transactional
    public Map<String, Object> importer(String uuid, String nomFichier, InputStream flux) {
        User user = da(uuid);
        Rapport rapport = analyser(user, nomFichier, flux);
        if (!rapport.importable()) {
            throw new ApiException(rapport.blocage() == null ? "Aucune fiche à importer" : rapport.blocage());
        }
        Map<String, Object> agence = repository.agence(user.getAgenceId());
        Long delegationId = agence == null || agence.get("delegation_id") == null ? user.getDelegationId()
                : ((Number) agence.get("delegation_id")).longValue();
        String nom = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        Long lotId;
        try {
            lotId = repository.creerLot(user.getAgenceId(), delegationId, user.getUserId(), nom, nomFichier,
                    rapport.nbLignes(), rapport.acceptees().size(), rapport.refusees().size());
        } catch (DuplicateKeyException e) {
            throw new ApiException("Un lot est déjà en cours pour votre agence : terminez-le avant d'importer.");
        }
        Map<String, Integer> parPs = new LinkedHashMap<>();
        for (Acceptee a : rapport.acceptees()) {
            repository.ajouterFiche(lotId, a.codCliente(), a.codePs(), a.nom(), a.observation(), a.safVerifie(),
                    a.anomalies().isEmpty() ? null : String.join(",", a.anomalies()), a.reprise(), a.corrigeLe());
            parPs.merge(a.codePs(), 1, Integer::sum);
        }
        log.info("[LOT CORRECTIONS] lot {} importe par {} (agence {}) : {} fiches, {} refusees",
                lotId, user.getUserId(), user.getAgenceId(), rapport.acceptees().size(), rapport.refusees().size());
        prevenirLesAgents(parPs);
        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("lot", repository.lot(lotId));
        resultat.put("nbFiches", rapport.acceptees().size());
        resultat.put("nbRefusees", rapport.refusees().size());
        return resultat;
    }

    /** Ni nom de membre ni detail : une notification se lit sur un ecran verrouille. */
    private void prevenirLesAgents(Map<String, Integer> parPs) {
        for (Map.Entry<String, Integer> e : parPs.entrySet()) {
            try {
                for (Map<String, Object> agent : repository.agentsDuPointDeService(e.getKey())) {
                    notifications.publier(APublier.de(((Number) agent.get("userId")).longValue(), NotificationMobile.DOSSIER,
                            "Corrections à faire", e.getValue() + " fiche(s) de membre à corriger pour votre point de service. "
                                    + "Ouvrez « Corrections à faire » dans digi.", null));
                }
            } catch (Exception ex) {
                log.warn("[LOT CORRECTIONS] agents du point de service {} non prevenus : {}", e.getKey(), ex.getMessage());
            }
        }
    }

    /** Les fiches d'un lot de l'agence du DA (ou du perimetre de celui qui suit). */
    public List<Map<String, Object>> fichesDuLot(String uuid, Long lotId) {
        habilitations.exigerUneDe(uuid, RUBRIQUE_IMPORT, RUBRIQUE_SUIVI);
        Map<String, Object> lot = repository.lot(lotId);
        if (lot == null) {
            throw new ApiException("Lot introuvable");
        }
        exigerDansLePerimetre(uuid, nombre(lot.get("agenceId")), nombre(lot.get("delegationId")));
        repository.synchroniser();
        return repository.fiches(lotId, null, false);
    }

    /** Le DA sort du lot une fiche qu'aucune correction ne peut regler ; le motif est obligatoire. */
    @Transactional
    public void ecarter(String uuid, Long ficheId, String motif, String commentaire) {
        User user = da(uuid);
        Map<String, Object> fiche = repository.fiche(ficheId);
        if (fiche == null || !user.getAgenceId().equals(nombre(fiche.get("agenceId")))) {
            throw new ApiException("Cette fiche n'appartient pas à un lot de votre agence");
        }
        if (motif == null || repository.motifsEcart().stream().noneMatch(m -> motif.equals(m.get("code")))) {
            throw new ApiException("Choisissez le motif de l'écart dans la liste");
        }
        if (repository.ecarter(ficheId, motif, commentaire, user.getUserId()) == 0) {
            throw new ApiException("Cette fiche est déjà terminée");
        }
        log.info("[LOT CORRECTIONS] fiche {} ecartee par {} : {}", ficheId, user.getUserId(), motif);
        repository.synchroniser();
    }

    // ==================== La liste de l'agent ====================

    /** Les fiches des lots ouverts qui reviennent au point de service de l'agent. */
    public Map<String, Object> aFaire(String uuid) {
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !Set.of("AGENT_CREDIT", "AGENT_CORRECTEUR").contains(String.valueOf(user.getRole()))) {
            throw new ApiException("Cette liste est celle des agents du point de service");
        }
        String codePs = repository.codeDuPointDeService(user.getPointventeId());
        if (codePs == null || codePs.isBlank()) {
            throw new ApiException("Aucun point de service rattaché à votre compte — contactez l'administrateur");
        }
        repository.synchroniser();
        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("codePs", codePs);
        resultat.put("userId", user.getUserId());
        // Saisir une correction demande l'habilitation de l'agent ; la valider, non (regle existante du menu).
        resultat.put("peutCorriger", "AGENT_CORRECTEUR".equals(user.getRole()) || user.isAuthorized());
        resultat.put("peutValider", "AGENT_CREDIT".equals(user.getRole()));
        // Un agent de credit autorise dans le back-office saisit ET valide ses propres corrections.
        resultat.put("peutValiderSesSaisies", "AGENT_CREDIT".equals(user.getRole()) && user.isAuthorized());
        resultat.put("fiches", repository.fiches(null, codePs, true));
        return resultat;
    }

    /**
     * Regle des deux personnes (arbitrage du 02/12/2026) : la correction d'une fiche de lot est
     * validee par une autre personne que celle qui l'a saisie — un autre agent du point de
     * service, ou le directeur d'agence quand l'agent est seul. Les corrections hors lot gardent
     * le fonctionnement d'avant. Appele juste avant la mise a jour de SAF.
     *
     * <p>Exception (05/12/2026) : l'agent « autorise » dans le back-office tient les deux roles
     * dans son point de service — il saisit puis valide ses propres corrections. L'autorisation,
     * accordee compte par compte par l'administration, vaut double regard.</p>
     */
    public void exigerUnAutreValideur(User validateur, String codCliente) {
        if (validateur == null || validateur.getUserId() == null || validateur.isAuthorized()) {
            return;
        }
        Map<String, Object> fiche = repository.ficheOuverteDuMembre(codCliente);
        if (fiche == null || fiche.get("saisiParUserId") == null) {
            return;
        }
        if (validateur.getUserId().equals(nombre(fiche.get("saisiParUserId")))) {
            throw new ApiException("Cette correction fait partie du lot importé par votre directeur d'agence : elle doit être "
                    + "validée par une autre personne que celle qui l'a saisie (un autre agent du point de service, "
                    + "ou le directeur d'agence) — sauf si votre compte est autorisé à saisir et valider.");
        }
    }

    // ==================== Le suivi ====================

    /**
     * Le tableau de bord pour un niveau : le reseau (lignes = delegations), une delegation
     * (lignes = agences) ou une agence (lignes = points de service). Le perimetre du compte
     * borne le niveau le plus haut qu'il peut demander.
     */
    public Map<String, Object> suivi(String uuid, Long delegationId, Long agenceId, boolean tous) {
        habilitations.exiger(uuid, RUBRIQUE_SUIVI);
        PerimetreCorrectionService.Perimetre p = perimetres.perimetreDe(uuid);
        if (p.agenceId() != null) {
            agenceId = p.agenceId();
            delegationId = null;
        } else if (p.delegationId() != null) {
            delegationId = p.delegationId();
            if (agenceId != null) {
                Map<String, Object> a = repository.agence(agenceId);
                if (a == null || !p.delegationId().equals(nombre(a.get("delegation_id")))) {
                    throw new ApiException("Cette agence n'appartient pas à votre délégation");
                }
            }
        }
        repository.synchroniser();
        Map<String, Object> parametres = repository.parametres();
        String niveau = agenceId != null ? "PS" : delegationId != null ? "AGENCE" : "DELEGATION";
        // Un lot termine compte encore pendant la fenetre « sans import » : l'agence qui a fini
        // reste visible, avec son verdict TERMINE, et ses validations restent dans le rythme.
        int fenetre = (int) entier(parametres.get("joursSansImport"));
        List<Map<String, Object>> lignes = lignes(repository.suivi(niveau, delegationId, agenceId, tous, fenetre), parametres);

        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("niveau", niveau);
        resultat.put("perimetre", p.agenceId() != null ? "AGENCE" : p.delegationId() != null ? "DELEGATION" : "RESEAU");
        resultat.put("delegationId", delegationId);
        resultat.put("agenceId", agenceId);
        if (agenceId != null) {
            Map<String, Object> a = repository.agence(agenceId);
            resultat.put("agence", a == null ? null : a.get("libele"));
            resultat.put("delegation", a == null ? null : a.get("delegation"));
            resultat.put("delegationDeLAgence", a == null ? null : a.get("delegation_id"));
            resultat.put("lots", repository.lotsDeLAgence(agenceId, 12));
        }
        if (agenceId == null && delegationId != null) {
            resultat.put("delegation", repository.libelleDeLaDelegation(delegationId));
        }
        resultat.put("lignes", lignes);
        resultat.put("total", total(lignes, parametres));
        List<Map<String, Object>> reste = repository.pointsDeServiceAvecReste(delegationId, agenceId);
        int joursSurveiller = (int) entier(parametres.get("joursSurveiller"));
        List<Map<String, Object>> aInterpeller = new ArrayList<>();
        for (Map<String, Object> l : reste) {
            long jours = entier(l.get("jours"));
            if (jours < joursSurveiller) {
                continue;
            }
            long importees = entier(l.get("importees")), restantes = entier(l.get("restantes"));
            Map<String, Object> ligne = new LinkedHashMap<>(l);
            ligne.put("etat", etat(jours, importees == 0 ? 100 : 100.0 * (importees - restantes) / importees, 1, parametres));
            aInterpeller.add(ligne);
        }
        resultat.put("aInterpeller", aInterpeller);
        resultat.put("agencesSansImport", repository.agencesSansImport(delegationId, agenceId,
                (int) entier(parametres.get("joursSansImport"))));
        resultat.put("horsLot", repository.horsLot(niveau, delegationId, agenceId));
        resultat.put("evolution", repository.evolution(delegationId, agenceId, (int) entier(parametres.get("joursRetard"))));
        resultat.put("activite", repository.activiteParJour(delegationId, agenceId));
        // Le score des DA du perimetre : la delegation (ou le reseau), ou la seule agence consultee.
        resultat.put("scoreDa", scores.scores(agenceId != null ? null : delegationId, agenceId));
        resultat.put("parametres", parametres);
        return resultat;
    }

    /** Un point de service : ses fiches des lots ouverts, et ce que chaque agent y a fait. */
    public Map<String, Object> pointDeService(String uuid, String codePs) {
        habilitations.exigerUneDe(uuid, RUBRIQUE_SUIVI, RUBRIQUE_IMPORT);
        PerimetreCorrectionService.Perimetre p = perimetres.perimetreDe(uuid);
        if (!p.toutReseau()) {
            boolean dedans = p.agenceId() != null
                    ? repository.pointsDeServiceDeLAgence(p.agenceId()).containsKey(codePs)
                    : repository.suivi("AGENCE", p.delegationId(), null, true, 0).stream().anyMatch(a ->
                            repository.pointsDeServiceDeLAgence(Long.valueOf(String.valueOf(a.get("cle")))).containsKey(codePs));
            if (!dedans) {
                throw new ApiException("Ce point de service n'est pas dans votre périmètre");
            }
        }
        repository.synchroniser();
        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("codePs", codePs);
        resultat.put("fiches", repository.fiches(null, codePs, true));
        resultat.put("agents", repository.activiteDesAgents(codePs));
        return resultat;
    }

    public Map<String, Object> parametres(String uuid) {
        habilitations.exigerUneDe(uuid, RUBRIQUE_SUIVI, RUBRIQUE_IMPORT);
        return repository.parametres();
    }

    /** Les paliers et le plafond : la DSIG et l'administrateur seulement. */
    public Map<String, Object> reglerParametres(String uuid, Map<String, Object> corps) {
        User user = userClient.getUserByUuid(uuid);
        boolean dsig = user != null && ("SUPER_ADMIN".equals(user.getRole())
                || ("MANAGER".equals(user.getRole()) && "DSIG".equalsIgnoreCase(user.getService())));
        if (!dsig) {
            throw new ApiException("Le réglage des paliers est réservé à la DSIG");
        }
        Map<String, Object> actuels = repository.parametres();
        int js = borne(corps, actuels, "joursSurveiller", 1, 365), ps = borne(corps, actuels, "pctSurveiller", 1, 100);
        int jr = borne(corps, actuels, "joursRetard", 1, 365), jc = borne(corps, actuels, "joursCritique", 1, 730);
        int pl = borne(corps, actuels, "plafondLot", 1, CorrectionLotFichier.LIGNES_MAX);
        int si = borne(corps, actuels, "joursSansImport", 1, 365);
        if (!(js < jr && jr < jc)) {
            throw new ApiException("Les paliers doivent se suivre : à surveiller, puis en retard, puis critique");
        }
        String par = ((user.getFirstName() == null ? "" : user.getFirstName()) + " " + (user.getLastName() == null ? "" : user.getLastName())).trim();
        repository.reglerParametres(js, ps, jr, jc, pl, si, par);
        // Les reglages du score des DA (V239) : poids en points, delais en jours, seuils en %.
        Map<String, Integer> score = new LinkedHashMap<>();
        for (String cle : CorrectionLotRepository.CLES_SCORE) {
            int max = cle.endsWith("Pct") ? 100 : cle.startsWith("scorePoids") ? 100 : cle.endsWith("Jours") ? 730 : 100000;
            score.put(cle, borne(corps, actuels, cle, 0, max));
        }
        if (score.get("scorePeriodeJours") < 1) {
            throw new ApiException("La période du score doit être d'au moins un jour");
        }
        if (score.get("scoreDelaiPleinJours") >= score.get("scoreDelaiNulJours")
                || score.get("scoreQualitePleinePct") >= score.get("scoreQualiteNullePct")) {
            throw new ApiException("Le délai (ou le taux) « plein » doit être inférieur au « nul »");
        }
        repository.reglerParametresScore(score, par);
        return repository.parametres();
    }

    private static int borne(Map<String, Object> corps, Map<String, Object> actuels, String cle, int min, int max) {
        Object v = corps.get(cle) == null ? actuels.get(cle) : corps.get(cle);
        int n;
        try {
            n = (int) Math.round(Double.parseDouble(String.valueOf(v)));
        } catch (NumberFormatException e) {
            throw new ApiException("Valeur invalide pour " + cle);
        }
        if (n < min || n > max) {
            throw new ApiException("Valeur hors bornes pour " + cle + " (" + min + " à " + max + ")");
        }
        return n;
    }

    private void exigerDansLePerimetre(String uuid, Long agenceId, Long delegationId) {
        PerimetreCorrectionService.Perimetre p = perimetres.perimetreDe(uuid);
        if ((p.agenceId() != null && !p.agenceId().equals(agenceId))
                || (p.delegationId() != null && !p.delegationId().equals(delegationId))) {
            throw new ApiException("Ce lot n'est pas dans votre périmètre");
        }
    }

    // ==================== Les indicateurs, isoles pour etre eprouves sans base ====================

    /** Complete chaque ligne : restantes, avancement, jours depuis l'import, rythme, fin prevue, etat. */
    static List<Map<String, Object>> lignes(List<Map<String, Object>> brutes, Map<String, Object> parametres) {
        List<Map<String, Object>> lignes = new ArrayList<>();
        for (Map<String, Object> b : brutes) {
            lignes.add(completer(new LinkedHashMap<>(b), parametres, LocalDate.now()));
        }
        return lignes;
    }

    static Map<String, Object> completer(Map<String, Object> l, Map<String, Object> parametres, LocalDate aujourdhui) {
        long importees = entier(l.get("importees"));
        long terminees = entier(l.get("validees")) + entier(l.get("ecartees"));
        long restantes = importees - terminees;
        long ouvertes = entier(l.get("ouvertes")), ouvertesTerminees = entier(l.get("ouvertesTerminees"));
        long lotsOuverts = entier(l.get("lotsOuverts"));
        Long jours = null;
        Object import_ = l.get("plusAncienImport");
        if (import_ != null) {
            LocalDate d = import_ instanceof java.sql.Timestamp t ? t.toLocalDateTime().toLocalDate()
                    : LocalDate.parse(String.valueOf(import_).substring(0, 10));
            jours = java.time.temporal.ChronoUnit.DAYS.between(d, aujourdhui);
        }
        // Un lot de trois jours se juge sur trois jours : diviser ses validations par sept le ferait
        // paraitre deux fois plus lent qu'il n'est.
        long fenetre = jours == null ? 7 : Math.max(1, Math.min(7, jours));
        double rythme = entier(l.get("validees7j")) / (double) fenetre;
        Double necessaire = rythmeNecessaire(restantes, jours, entier(parametres.get("joursRetard")));
        l.put("restantes", restantes);
        l.put("avancement", importees == 0 ? 0 : Math.round(1000.0 * terminees / importees) / 10.0);
        l.put("jours", jours);
        l.put("rythme", Math.round(rythme * 10) / 10.0);
        l.put("rythmeNecessaire", necessaire == null ? null : Math.round(necessaire * 10) / 10.0);
        // Une agence du referentiel sans aucun lot dans la fenetre : ni terminee, ni en cours.
        boolean sansImport = importees == 0 && lotsOuverts == 0;
        l.put("verdict", sansImport ? "PAS_D_IMPORT" : verdict(lotsOuverts, restantes, jours, entier(parametres.get("joursRetard")),
                entier(l.get("aValider")) + entier(l.get("rejetees")) + entier(l.get("validees")), rythme, necessaire));
        l.put("finPrevue", finPrevue(restantes, rythme, aujourdhui));
        l.put("etat", sansImport ? "PAS_D_IMPORT" : etat(jours == null ? 0 : jours,
                ouvertes == 0 ? 100 : 100.0 * ouvertesTerminees / ouvertes, lotsOuverts, parametres));
        return l;
    }

    /** La ligne de total d'un niveau : memes colonnes, sommees. */
    static Map<String, Object> total(List<Map<String, Object>> lignes, Map<String, Object> parametres) {
        Map<String, Object> t = new LinkedHashMap<>();
        for (String c : List.of("importees", "aCorriger", "aValider", "rejetees", "validees", "ecartees", "ouvertes",
                "ouvertesTerminees", "validees7j", "lotsOuverts")) {
            t.put(c, lignes.stream().mapToLong(l -> entier(l.get(c))).sum());
        }
        t.put("plusAncienImport", lignes.stream().map(l -> l.get("plusAncienImport")).filter(java.util.Objects::nonNull)
                .map(String::valueOf).min(String::compareTo).orElse(null));
        return completer(t, parametres, LocalDate.now());
    }

    /**
     * La date a laquelle le reste sera termine si le rythme des sept derniers jours se
     * maintient ; nul quand rien ne reste, ou quand rien n'a ete valide de la semaine — il n'y
     * a alors aucune date honnete a annoncer, et l'ecran le dit.
     */
    static LocalDate finPrevue(long restantes, double rythmeParJour, LocalDate aujourdhui) {
        if (restantes <= 0 || rythmeParJour <= 0) {
            return null;
        }
        return aujourdhui.plusDays((long) Math.ceil(restantes / rythmeParJour));
    }

    /**
     * Les validations par jour qu'il faut tenir pour finir dans le delai du palier « en retard »
     * (30 jours par defaut), compte depuis l'import du lot ouvert le plus ancien. Nul quand le
     * delai est deja depasse : il n'y a plus de rythme qui rattrape.
     */
    static Double rythmeNecessaire(long restantes, Long jours, long delai) {
        if (restantes <= 0) {
            return 0.0;
        }
        long reste = delai - (jours == null ? 0 : jours);
        return reste <= 0 ? null : restantes / (double) reste;
    }

    /**
     * Le verdict d'une ligne, fonde sur le RYTHME et non sur l'age du lot : un lot de trois jours
     * qui n'avance pas est en retard, meme s'il est loin du palier. C'est ce que l'ecran affiche ;
     * {@code etat} (paliers d'age) reste la base des relances.
     */
    static String verdict(long lotsOuverts, long restantes, Long jours, long delai, long entamees,
                          double rythme, Double necessaire) {
        if (lotsOuverts == 0 || restantes <= 0) {
            return "TERMINE";
        }
        if (jours == null || jours == 0) {
            return "IMPORTE_AUJOURDHUI";
        }
        if (jours >= delai || necessaire == null) {
            return "DELAI_DEPASSE";
        }
        if (entamees == 0) {
            return "PAS_DEMARRE";
        }
        if (rythme >= necessaire) {
            return "DANS_LES_TEMPS";
        }
        return rythme >= necessaire / 2 ? "EN_RETARD" : "TRES_EN_RETARD";
    }

    /** A l'heure, a surveiller (J+15 sous 50 %), en retard (J+30), critique (J+45) ; termine sans lot ouvert. */
    static String etat(long jours, double pctTermine, long lotsOuverts, Map<String, Object> parametres) {
        if (lotsOuverts == 0) {
            return "TERMINE";
        }
        if (jours >= entier(parametres.get("joursCritique"))) {
            return "CRITIQUE";
        }
        if (jours >= entier(parametres.get("joursRetard"))) {
            return "EN_RETARD";
        }
        if (jours >= entier(parametres.get("joursSurveiller")) && pctTermine < entier(parametres.get("pctSurveiller"))) {
            return "A_SURVEILLER";
        }
        return "A_L_HEURE";
    }

    static long entier(Object o) {
        return o == null ? 0 : o instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(o));
    }

    private static Long nombre(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }
}
