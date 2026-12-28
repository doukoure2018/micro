package io.digiservices.ecreditservice.repository;

import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/**
 * Journal des credits clotures avec reste du (V240). Une ligne ouverte par credit, fermee quand
 * le credit n'est plus en anomalie dans SAF : plan solde, ou credit rouvert.
 *
 * <p>Jumeau de {@link CompteMalAdosseRepository}. C'est ce journal qui permet de dire
 * « nouveau » : sans lui, chaque passage horaire renverrait les memes lignes.</p>
 *
 * <p>Les fragments de requete partages sont bordes d'espaces, et jamais colles a la fin d'un bloc
 * de texte : Java retire les espaces de fin de ligne d'un bloc de texte, et
 * {@code WHERE """ + FRAGMENT} produit alors « WHEREa_traiter ». Les requetes construites par
 * morceaux sont donc des chaines ordinaires, verifiees par {@code CreditClotureResteDuSqlTest}.</p>
 */
@Repository
@RequiredArgsConstructor
public class CreditClotureResteDuRepository {

    /** Une ligne ouverte, telle que le rapprochement d'un passage a l'autre en a besoin. */
    public record Ouverte(Long id, String cle, String famille, boolean signalee) {
    }

    private final JdbcClient jdbcClient;

    /**
     * Le volet d'une ligne lue dans SAF : absent = CLOTURE, le seul volet avant V244. Tout le
     * rapprochement est borne a UN volet, pour qu'une lecture SAF en echec ou un premier passage
     * de l'un ne touche jamais les lignes de l'autre.
     */
    public static String volet(String volet) {
        return volet == null || volet.isBlank() ? CreditClotureResteDuDto.VOLET_CLOTURE : volet.trim();
    }

    /** Ce volet n'a encore jamais rien enregistre : son premier passage est un etat des lieux. */
    public boolean journalVide(String volet) {
        return jdbcClient.sql("SELECT count(*) FROM credit_cloture_anomalie WHERE volet = :volet")
                .param("volet", volet(volet)).query(Integer.class).single() == 0;
    }

    /** Les lignes encore ouvertes, avec leur famille et le fait d'avoir deja ete signalees. */
    public List<Ouverte> ouvertes(String volet) {
        return jdbcClient.sql("""
                        SELECT id, cod_agencia || '-' || num_credito AS cle, famille,
                               (signale_at IS NOT NULL) AS signalee
                          FROM credit_cloture_anomalie
                         WHERE corrige_at IS NULL AND volet = :volet
                        """)
                .param("volet", volet(volet))
                .query((rs, n) -> new Ouverte(rs.getLong("id"), rs.getString("cle"),
                        rs.getString("famille"), rs.getBoolean("signalee")))
                .list();
    }

    /** Ouvre une ligne pour un credit qui n'en a pas ; retourne l'identifiant cree. */
    public Long ouvrir(CreditClotureResteDuDto c, boolean aTraiter) {
        return parametres(jdbcClient.sql("""
                        INSERT INTO credit_cloture_anomalie (
                            cod_agencia, num_credito, cod_cliente, nom_cliente, des_agencia,
                            tip_credito, mon_credito, fec_apertura, fec_vencimiento, fec_cancelacion,
                            id_cuenta, nb_echeances, reste_capital, reste_interets, reste_autres,
                            reste_total, capital_paye, nb_paiements,
                            type_derniere_op, date_derniere_op, montant_derniere_op, agence_derniere_op,
                            prelevement_du, prelevement_paye, credit_suivant, solde_compte_remb,
                            famille, prelevement_partiel, recuperable_sur_compte, a_traiter,
                            saisi_par, nom_saisi_par, date_saisie, agent_credit, nom_agent_credit,
                            volet, ind_estado, mon_saldo, nb_lignes_plan, nb_echeances_prevues,
                            capital_ouvert, derniere_echeance, derniere_fermeture,
                            mon_decaisse, capital_mouvements, dernier_recu, type_dernier_recu,
                            capital_plan_ferme)
                        VALUES (
                            :codAgencia, :numCredito, :codCliente, :nomCliente, :desAgencia,
                            :tipCredito, :monCredito, :fecApertura, :fecVencimiento, :fecCancelacion,
                            :idCuenta, :nbEcheances, :resteCapital, :resteInterets, :resteAutres,
                            :resteTotal, :capitalPaye, :nbPaiements,
                            :typeDerniereOp, :dateDerniereOp, :montantDerniereOp, :agenceDerniereOp,
                            :prelevementDu, :prelevementPaye, :creditSuivant, :soldeCompteRemb,
                            :famille, :prelevementPartiel, :recuperableSurCompte, :aTraiter,
                            :saisiPar, :nomSaisiPar, :dateSaisie, :agentCredit, :nomAgentCredit,
                            :volet, :indEstado, :monSaldo, :nbLignesPlan, :nbEcheancesPrevues,
                            :capitalOuvert, :derniereEcheance, :derniereFermeture,
                            :monDecaisse, :capitalMouvements, :dernierRecu, :typeDernierRecu,
                            :capitalPlanFerme)
                        RETURNING id
                        """), c, aTraiter)
                .query(Long.class).single();
    }

    /**
     * Met a jour une ligne deja ouverte avec ce que SAF dit maintenant. Les montants bougent d'un
     * passage a l'autre (une echeance regularisee en partie, un compte credite), et
     * {@code famille_changee_at} n'est pose que si la nature de l'anomalie a reellement change.
     */
    public void rafraichir(CreditClotureResteDuDto c, boolean aTraiter) {
        parametres(jdbcClient.sql("""
                        UPDATE credit_cloture_anomalie
                           SET nb_echeances = :nbEcheances,
                               reste_capital = :resteCapital,
                               reste_interets = :resteInterets,
                               reste_autres = :resteAutres,
                               reste_total = :resteTotal,
                               capital_paye = :capitalPaye,
                               nb_paiements = :nbPaiements,
                               type_derniere_op = :typeDerniereOp,
                               date_derniere_op = :dateDerniereOp,
                               montant_derniere_op = :montantDerniereOp,
                               agence_derniere_op = :agenceDerniereOp,
                               prelevement_du = :prelevementDu,
                               prelevement_paye = :prelevementPaye,
                               credit_suivant = :creditSuivant,
                               solde_compte_remb = :soldeCompteRemb,
                               prelevement_partiel = :prelevementPartiel,
                               recuperable_sur_compte = :recuperableSurCompte,
                               a_traiter = :aTraiter,
                               id_cuenta = :idCuenta,
                               fec_cancelacion = COALESCE(:fecCancelacion, fec_cancelacion),
                               nom_cliente = COALESCE(:nomCliente, nom_cliente),
                               des_agencia = COALESCE(:desAgencia, des_agencia),
                               cod_cliente = COALESCE(:codCliente, cod_cliente),
                               tip_credito = COALESCE(:tipCredito, tip_credito),
                               mon_credito = COALESCE(:monCredito, mon_credito),
                               fec_apertura = COALESCE(:fecApertura, fec_apertura),
                               fec_vencimiento = COALESCE(:fecVencimiento, fec_vencimiento),
                               saisi_par = COALESCE(:saisiPar, saisi_par),
                               nom_saisi_par = COALESCE(:nomSaisiPar, nom_saisi_par),
                               date_saisie = COALESCE(:dateSaisie, date_saisie),
                               agent_credit = COALESCE(:agentCredit, agent_credit),
                               nom_agent_credit = COALESCE(:nomAgentCredit, nom_agent_credit),
                               ind_estado = COALESCE(:indEstado, ind_estado),
                               mon_saldo = :monSaldo,
                               nb_lignes_plan = :nbLignesPlan,
                               nb_echeances_prevues = COALESCE(:nbEcheancesPrevues, nb_echeances_prevues),
                               capital_ouvert = :capitalOuvert,
                               derniere_echeance = :derniereEcheance,
                               derniere_fermeture = :derniereFermeture,
                               mon_decaisse = COALESCE(:monDecaisse, mon_decaisse),
                               capital_mouvements = :capitalMouvements,
                               dernier_recu = :dernierRecu,
                               type_dernier_recu = :typeDernierRecu,
                               capital_plan_ferme = :capitalPlanFerme,
                               famille_changee_at = CASE WHEN famille <> :famille
                                                         THEN CURRENT_TIMESTAMP ELSE famille_changee_at END,
                               famille = :famille,
                               dernier_vu_at = CURRENT_TIMESTAMP
                         WHERE volet = :volet AND cod_agencia = :codAgencia AND num_credito = :numCredito
                           AND corrige_at IS NULL
                        """), c, aTraiter)
                .update();
    }

    /**
     * Ferme les lignes dont le credit n'apparait plus dans la liste SAF : le plan a ete solde, ou
     * le credit rouvert. La date de depart etant FIXE, un credit ne quitte jamais la liste parce
     * qu'il « vieillit » : son absence signifie bien qu'il n'est plus en anomalie. La preuve est
     * figee ici, et {@code COALESCE} garantit qu'elle ne sera jamais reecrite.
     */
    public int cloreLesAbsents(String volet, Collection<String> clesPresentes) {
        String filtre = clesPresentes.isEmpty() ? ""
                : " AND (cod_agencia || '-' || num_credito) NOT IN (:cles)";
        var spec = jdbcClient.sql("UPDATE credit_cloture_anomalie"
                + " SET corrige_at = CURRENT_TIMESTAMP,"
                + " fermeture_motif = 'CORRIGE',"
                + " reste_a_la_correction = COALESCE(reste_a_la_correction, reste_total),"
                + " famille_a_la_correction = COALESCE(famille_a_la_correction, famille)"
                + " WHERE corrige_at IS NULL AND volet = :volet" + filtre)
                .param("volet", volet(volet));
        if (!clesPresentes.isEmpty()) {
            spec = spec.param("cles", List.copyOf(clesPresentes));
        }
        return spec.update();
    }

    /**
     * Referme une ligne apres une verification demandee a l'ecran. Le premier constat est le bon :
     * la preuve n'est pas ecrasee si la surveillance horaire l'a deja posee.
     */
    public int cloreApresVerification(Long id, String conclusion, String motif, BigDecimal resteActuel) {
        return jdbcClient.sql("""
                UPDATE credit_cloture_anomalie
                   SET corrige_at = COALESCE(corrige_at, CURRENT_TIMESTAMP),
                       fermeture_motif = :motif,
                       verifie_saf_at = CURRENT_TIMESTAMP,
                       verification_conclusion = :conclusion,
                       reste_a_la_correction = COALESCE(reste_a_la_correction, :reste, reste_total),
                       famille_a_la_correction = COALESCE(famille_a_la_correction, famille)
                 WHERE id = :id
                """)
                .param("id", id).param("conclusion", conclusion).param("motif", motif)
                .param("reste", resteActuel)
                .update();
    }

    /**
     * L'anomalie tient : on garde la trace de la verification et on rafraichit ce que SAF dit
     * maintenant. Le reste a pu baisser (regularisation partielle), la famille a pu changer.
     */
    public int marquerVerifiee(Long id, String conclusion, String famille, BigDecimal resteTotal,
                               boolean aTraiter) {
        return jdbcClient.sql("""
                UPDATE credit_cloture_anomalie
                   SET verifie_saf_at = CURRENT_TIMESTAMP,
                       verification_conclusion = :conclusion,
                       reste_total = COALESCE(:reste, reste_total),
                       a_traiter = :aTraiter,
                       famille_changee_at = CASE WHEN famille <> :famille
                                                 THEN CURRENT_TIMESTAMP ELSE famille_changee_at END,
                       famille = :famille,
                       dernier_vu_at = CURRENT_TIMESTAMP
                 WHERE id = :id AND corrige_at IS NULL
                """)
                .param("id", id).param("conclusion", conclusion).param("famille", famille)
                .param("reste", resteTotal).param("aTraiter", aTraiter)
                .update();
    }

    /** Les anomalies ouvertes deja prises en charge : celles qu'une verification groupee vise. */
    public List<Long> prisesEnChargeOuvertes() {
        return jdbcClient.sql("""
                SELECT id FROM credit_cloture_anomalie
                 WHERE corrige_at IS NULL AND traite_at IS NOT NULL
                 ORDER BY traite_at
                """).query(Long.class).list();
    }

    /** Marque les lignes comme signalees : elles ne declencheront plus de courriel. */
    public void marquerSignalees(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbcClient.sql("UPDATE credit_cloture_anomalie SET signale_at = CURRENT_TIMESTAMP WHERE id IN (:ids)")
                .param("ids", List.copyOf(ids)).update();
    }

    /** Les volumes par famille sur les lignes ouvertes : ce que l'etat des lieux resume. */
    public List<Compteur> parFamille(String volet) {
        return jdbcClient.sql("""
                        SELECT famille AS cle, count(*) AS nombre,
                               COALESCE(sum(reste_total), 0) AS reste,
                               COALESCE(sum(reste_capital), 0) AS capital
                          FROM credit_cloture_anomalie WHERE corrige_at IS NULL AND volet = :volet
                         GROUP BY famille ORDER BY 2 DESC
                        """)
                .param("volet", volet(volet))
                .query((rs, n) -> new Compteur(rs.getString("cle"), rs.getLong("nombre"),
                        rs.getBigDecimal("reste"), rs.getBigDecimal("capital")))
                .list();
    }

    public record Compteur(String cle, long nombre, BigDecimal reste, BigDecimal capital) {
    }

    // ==================== Lecture de l'ecran ====================

    /**
     * A traiter = ce qui releve du courriel. La colonne est posee par le service a chaque passage,
     * a partir des reglages (familles alertees, seuil d'alerte des interets) : l'ecran, la relance
     * et le courriel ne peuvent donc pas diverger. Borde d'espaces, voir l'en-tete de la classe.
     */
    static final String A_TRAITER = " a_traiter ";

    /** Un regroupement : famille, agence ou usager de saisie. */
    public record Groupe(String cle, String libelle, long nb, long nbATraiter, long nbRecuperables,
                         BigDecimal resteTotal, BigDecimal resteCapital, BigDecimal soldeSaf) {
    }

    /** Une ligne complete, telle que l'ecran et le classeur la lisent. */
    public record Ligne(Long id, String codAgencia, String desAgencia, Long numCredito,
                        String codCliente, String nomCliente, Integer tipCredito,
                        BigDecimal monCredito, LocalDate fecApertura, LocalDate fecVencimiento,
                        LocalDate fecCancelacion, String idCuenta,
                        Integer nbEcheances, BigDecimal resteCapital, BigDecimal resteInterets,
                        BigDecimal resteAutres, BigDecimal resteTotal,
                        BigDecimal capitalPaye, Integer nbPaiements,
                        Integer typeDerniereOp, LocalDate dateDerniereOp, BigDecimal montantDerniereOp,
                        String agenceDerniereOp, BigDecimal prelevementDu, BigDecimal prelevementPaye,
                        Long creditSuivant, BigDecimal soldeCompteRemb,
                        String famille, boolean prelevementPartiel, boolean recuperableSurCompte,
                        String saisiPar, String nomSaisiPar, LocalDateTime dateSaisie,
                        String agentCredit, String nomAgentCredit,
                        OffsetDateTime detecteAt, OffsetDateTime dernierVuAt,
                        OffsetDateTime familleChangeeAt, OffsetDateTime signaleAt,
                        OffsetDateTime corrigeAt, String fermetureMotif,
                        BigDecimal resteALaCorrection, String familleALaCorrection,
                        OffsetDateTime verifieSafAt, String verificationConclusion,
                        String traitePar, OffsetDateTime traiteAt, String commentaire,
                        boolean aTraiter,
                        String volet, String indEstado, BigDecimal monSaldo,
                        Integer nbLignesPlan, Integer nbEcheancesPrevues, BigDecimal capitalOuvert,
                        LocalDate derniereEcheance, LocalDate derniereFermeture,
                        BigDecimal monDecaisse, BigDecimal capitalMouvements, LocalDate dernierRecu,
                        Integer typeDernierRecu, BigDecimal capitalPlanFerme) {
    }

    /**
     * Les filtres de l'ecran. {@code tout} leve la restriction aux cas a traiter ;
     * {@code recuperables} ne garde que les credits dont le compte couvre le reste du.
     * Le {@code volet} borne toujours la lecture : absent, c'est CLOTURE.
     */
    public record Filtres(String volet, String famille, String codAgencia, String saisiPar, String recherche,
                          boolean recuperables, boolean inclureCorriges, boolean tout) {
    }

    public record Compteurs(long nbOuvertes, BigDecimal resteTotal, BigDecimal resteCapital,
                            long nbATraiter, long nbRecuperables, long nbPrises,
                            long nbPrisesAnciennes, long nbAujourdhui, long nbCorrigeesCeMois,
                            BigDecimal soldeSaf) {
    }

    /** Les compteurs de tete, calcules sur la TOTALITE du stock ouvert du volet. */
    public Compteurs compteurs(String volet) {
        return jdbcClient.sql(SQL_COMPTEURS)
                .param("volet", volet(volet))
                .query((rs, n) -> new Compteurs(rs.getLong("nb_ouvertes"), rs.getBigDecimal("reste"),
                        rs.getBigDecimal("capital"), rs.getLong("nb_a_traiter"),
                        rs.getLong("nb_recuperables"), rs.getLong("nb_prises"),
                        rs.getLong("nb_prises_anciennes"), rs.getLong("nb_aujourdhui"),
                        corrigeesCeMois(volet), rs.getBigDecimal("solde_saf")))
                .single();
    }

    static final String SQL_COMPTEURS = "SELECT count(*) AS nb_ouvertes,"
            + " COALESCE(sum(reste_total), 0) AS reste,"
            + " COALESCE(sum(reste_capital), 0) AS capital,"
            + " COALESCE(sum(mon_saldo), 0) AS solde_saf,"
            + " count(*) FILTER (WHERE " + A_TRAITER + ") AS nb_a_traiter,"
            + " count(*) FILTER (WHERE recuperable_sur_compte) AS nb_recuperables,"
            + " count(*) FILTER (WHERE traite_at IS NOT NULL) AS nb_prises,"
            + " count(*) FILTER (WHERE traite_at < CURRENT_TIMESTAMP - INTERVAL '7 days') AS nb_prises_anciennes,"
            + " count(*) FILTER (WHERE detecte_at::date = CURRENT_DATE) AS nb_aujourdhui"
            + " FROM credit_cloture_anomalie WHERE corrige_at IS NULL AND volet = :volet";

    private long corrigeesCeMois(String volet) {
        // Seules les vraies regularisations comptent : une ligne sortie de la regle a ete fermee,
        // pas regularisee.
        return jdbcClient.sql("SELECT count(*) FROM credit_cloture_anomalie"
                + " WHERE corrige_at >= date_trunc('month', CURRENT_DATE) AND volet = :volet"
                + " AND COALESCE(fermeture_motif, 'CORRIGE') = 'CORRIGE'")
                .param("volet", volet(volet)).query(Long.class).single();
    }

    public List<Groupe> parFamilleDetail(String volet) {
        return groupes(volet, "famille", "famille", null);
    }

    /** Par point de service : le code SAF et son libelle, le plus charge en premier. */
    public List<Groupe> parAgence(String volet) {
        return groupes(volet, "cod_agencia", "cod_agencia", "COALESCE(max(des_agencia), '')");
    }

    /** Par usager SAF ayant saisi le credit : la cle reste le code, qui filtre l'ecran. */
    public List<Groupe> parUsager(String volet) {
        return groupes(volet, "COALESCE(saisi_par, '(inconnu)')", "COALESCE(saisi_par, '(inconnu)')",
                "COALESCE(max(nom_saisi_par), '')");
    }

    private List<Groupe> groupes(String volet, String expression, String groupBy, String libelle) {
        return jdbcClient.sql(sqlGroupes(expression, groupBy, libelle))
                .param("volet", volet(volet))
                .query((rs, n) -> new Groupe(rs.getString("cle"), rs.getString("libelle"),
                        rs.getLong("nb"), rs.getLong("nb_a_traiter"), rs.getLong("nb_recuperables"),
                        rs.getBigDecimal("reste"), rs.getBigDecimal("capital"),
                        rs.getBigDecimal("solde_saf")))
                .list();
    }

    static String sqlGroupes(String expression, String groupBy, String libelle) {
        return "SELECT " + expression + " AS cle,"
                + (libelle == null ? " '' AS libelle," : " " + libelle + " AS libelle,")
                + " count(*) AS nb,"
                + " count(*) FILTER (WHERE " + A_TRAITER + ") AS nb_a_traiter,"
                + " count(*) FILTER (WHERE recuperable_sur_compte) AS nb_recuperables,"
                + " COALESCE(sum(reste_total), 0) AS reste,"
                + " COALESCE(sum(reste_capital), 0) AS capital,"
                + " COALESCE(sum(mon_saldo), 0) AS solde_saf"
                + " FROM credit_cloture_anomalie WHERE corrige_at IS NULL AND volet = :volet"
                + " GROUP BY " + groupBy
                + " ORDER BY 6 DESC, 8 DESC, 3 DESC";
    }

    /** Le nombre de lignes que le filtre retient, avant plafonnement de la liste. */
    public long compterLignes(Filtres f) {
        return parametres(jdbcClient.sql(
                        "SELECT count(*) FROM credit_cloture_anomalie WHERE " + filtre(f)), f)
                .query(Long.class).single();
    }

    /** Les lignes retenues par le filtre, plafonnees ; le classeur prend tout. */
    public List<Ligne> lignes(Filtres f, int limite) {
        return parametres(jdbcClient.sql(sqlLignes(f)), f)
                .param("limite", limite)
                .query((rs, n) -> new Ligne(rs.getLong("id"), rs.getString("cod_agencia"),
                        rs.getString("des_agencia"), rs.getLong("num_credito"),
                        rs.getString("cod_cliente"), rs.getString("nom_cliente"),
                        entier(rs.getObject("tip_credito")),
                        rs.getBigDecimal("mon_credito"),
                        rs.getObject("fec_apertura", LocalDate.class),
                        rs.getObject("fec_vencimiento", LocalDate.class),
                        rs.getObject("fec_cancelacion", LocalDate.class),
                        rs.getString("id_cuenta"),
                        entier(rs.getObject("nb_echeances")),
                        rs.getBigDecimal("reste_capital"), rs.getBigDecimal("reste_interets"),
                        rs.getBigDecimal("reste_autres"), rs.getBigDecimal("reste_total"),
                        rs.getBigDecimal("capital_paye"), entier(rs.getObject("nb_paiements")),
                        entier(rs.getObject("type_derniere_op")),
                        rs.getObject("date_derniere_op", LocalDate.class),
                        rs.getBigDecimal("montant_derniere_op"), rs.getString("agence_derniere_op"),
                        rs.getBigDecimal("prelevement_du"), rs.getBigDecimal("prelevement_paye"),
                        entierLong(rs.getObject("credit_suivant")),
                        rs.getBigDecimal("solde_compte_remb"),
                        rs.getString("famille"), rs.getBoolean("prelevement_partiel"),
                        rs.getBoolean("recuperable_sur_compte"),
                        rs.getString("saisi_par"), rs.getString("nom_saisi_par"),
                        rs.getObject("date_saisie", LocalDateTime.class),
                        rs.getString("agent_credit"), rs.getString("nom_agent_credit"),
                        rs.getObject("detecte_at", OffsetDateTime.class),
                        rs.getObject("dernier_vu_at", OffsetDateTime.class),
                        rs.getObject("famille_changee_at", OffsetDateTime.class),
                        rs.getObject("signale_at", OffsetDateTime.class),
                        rs.getObject("corrige_at", OffsetDateTime.class),
                        rs.getString("fermeture_motif"),
                        rs.getBigDecimal("reste_a_la_correction"), rs.getString("famille_a_la_correction"),
                        rs.getObject("verifie_saf_at", OffsetDateTime.class),
                        rs.getString("verification_conclusion"),
                        rs.getString("traite_par"),
                        rs.getObject("traite_at", OffsetDateTime.class),
                        rs.getString("commentaire"), rs.getBoolean("a_traiter"),
                        rs.getString("volet"), rs.getString("ind_estado"), rs.getBigDecimal("mon_saldo"),
                        entier(rs.getObject("nb_lignes_plan")), entier(rs.getObject("nb_echeances_prevues")),
                        rs.getBigDecimal("capital_ouvert"),
                        rs.getObject("derniere_echeance", LocalDate.class),
                        rs.getObject("derniere_fermeture", LocalDate.class),
                        rs.getBigDecimal("mon_decaisse"), rs.getBigDecimal("capital_mouvements"),
                        rs.getObject("dernier_recu", LocalDate.class),
                        entier(rs.getObject("type_dernier_recu")),
                        rs.getBigDecimal("capital_plan_ferme")))
                .list();
    }

    /** Postgres rend un {@code integer} en Integer et un {@code bigint} en Long : passer par Number. */
    private static Integer entier(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private static Long entierLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static final String COLONNES_LIGNE = "SELECT id, cod_agencia, des_agencia, num_credito,"
            + " cod_cliente, nom_cliente, tip_credito, mon_credito,"
            + " fec_apertura, fec_vencimiento, fec_cancelacion, id_cuenta,"
            + " nb_echeances, reste_capital, reste_interets, reste_autres, reste_total,"
            + " capital_paye, nb_paiements,"
            + " type_derniere_op, date_derniere_op, montant_derniere_op, agence_derniere_op,"
            + " prelevement_du, prelevement_paye, credit_suivant, solde_compte_remb,"
            + " famille, prelevement_partiel, recuperable_sur_compte,"
            + " saisi_par, nom_saisi_par, date_saisie, agent_credit, nom_agent_credit,"
            + " detecte_at, dernier_vu_at, famille_changee_at, signale_at, corrige_at,"
            + " fermeture_motif, reste_a_la_correction, famille_a_la_correction,"
            + " verifie_saf_at, verification_conclusion,"
            + " (SELECT TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,''))"
            + "    FROM users u WHERE u.user_id = traite_par_user_id) AS traite_par,"
            + " traite_at, commentaire, a_traiter,"
            + " volet, ind_estado, mon_saldo, nb_lignes_plan, nb_echeances_prevues,"
            + " capital_ouvert, derniere_echeance, derniere_fermeture,"
            + " mon_decaisse, capital_mouvements, dernier_recu, type_dernier_recu, capital_plan_ferme"
            + " FROM credit_cloture_anomalie";

    static String sqlLignes(Filtres f) {
        return COLONNES_LIGNE + " WHERE " + filtre(f)
                + " ORDER BY a_traiter DESC, recuperable_sur_compte DESC,"
                + " reste_total DESC NULLS LAST, cod_agencia, num_credito LIMIT :limite";
    }

    static String filtre(Filtres f) {
        StringBuilder w = new StringBuilder(" volet = :volet ")
                .append(f.inclureCorriges() ? "" : " AND corrige_at IS NULL ");
        if (!f.tout()) {
            w.append(" AND ").append(A_TRAITER);
        }
        if (f.recuperables()) {
            w.append(" AND recuperable_sur_compte ");
        }
        if (vide(f.famille()) != null) {
            w.append(" AND famille = :famille ");
        }
        if (vide(f.codAgencia()) != null) {
            w.append(" AND cod_agencia = :codAgencia ");
        }
        if (vide(f.saisiPar()) != null) {
            w.append(" AND COALESCE(saisi_par, '') = :saisiPar ");
        }
        if (vide(f.recherche()) != null) {
            w.append(" AND (CAST(num_credito AS TEXT) LIKE '%' || :recherche || '%'")
                    .append(" OR LOWER(COALESCE(nom_cliente, '')) LIKE LOWER('%' || :recherche || '%')")
                    .append(" OR LOWER(COALESCE(nom_saisi_par, '')) LIKE LOWER('%' || :recherche || '%')")
                    .append(" OR LOWER(COALESCE(nom_agent_credit, '')) LIKE LOWER('%' || :recherche || '%')")
                    .append(" OR COALESCE(cod_cliente, '') LIKE '%' || :recherche || '%'")
                    .append(" OR COALESCE(id_cuenta, '') LIKE '%' || :recherche || '%') ");
        }
        return w.toString();
    }

    private JdbcClient.StatementSpec parametres(JdbcClient.StatementSpec spec, Filtres f) {
        spec = spec.param("volet", volet(f.volet()));
        if (vide(f.famille()) != null) {
            spec = spec.param("famille", vide(f.famille()));
        }
        if (vide(f.codAgencia()) != null) {
            spec = spec.param("codAgencia", vide(f.codAgencia()));
        }
        if (vide(f.saisiPar()) != null) {
            spec = spec.param("saisiPar", vide(f.saisiPar()));
        }
        if (vide(f.recherche()) != null) {
            spec = spec.param("recherche", vide(f.recherche()));
        }
        return spec;
    }

    private static String vide(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Le dernier passage reussi de la surveillance, pour dater ce que l'ecran montre. */
    public OffsetDateTime dernierPassage(String job) {
        return jdbcClient.sql("SELECT max(date_execution) FROM alerte_execution"
                        + " WHERE job = :job AND statut = 'SUCCES'")
                .param("job", job)
                .query(OffsetDateTime.class).optional().orElse(null);
    }


    // ==================== La relance des cas qui trainent ====================

    /** Une anomalie a relancer : de quoi ecrire la ligne du courriel sans la relire ailleurs. */
    public record ARelancer(Long id, String codAgencia, String desAgencia, Long numCredito,
                            String nomCliente, String famille, BigDecimal resteCapital,
                            BigDecimal resteTotal, LocalDate fecCancelacion, String saisiPar,
                            String nomSaisiPar, String traitePar, Long joursDepuis, int nbRelances,
                            BigDecimal monSaldo, BigDecimal monDecaisse) {
    }

    /**
     * Les anomalies qui trainent : prises en charge depuis plus de {@code jours} et toujours
     * ouvertes, ou a traiter depuis plus de {@code jours} et que personne n'a prises. Une ligne
     * relancee il y a moins de {@code intervalle} jours est ecartee.
     */
    public List<ARelancer> aRelancer(String volet, boolean prisesEnCharge, int jours, int intervalle) {
        return jdbcClient.sql(sqlARelancer(prisesEnCharge))
                .param("volet", volet(volet))
                .param("jours", jours).param("intervalle", intervalle)
                .query((rs, n) -> new ARelancer(rs.getLong("id"), rs.getString("cod_agencia"),
                        rs.getString("des_agencia"), rs.getLong("num_credito"),
                        rs.getString("nom_cliente"), rs.getString("famille"),
                        rs.getBigDecimal("reste_capital"), rs.getBigDecimal("reste_total"),
                        rs.getObject("fec_cancelacion", LocalDate.class),
                        rs.getString("saisi_par"), rs.getString("nom_saisi_par"),
                        rs.getString("traite_par"),
                        entierLong(rs.getObject("jours_depuis")), rs.getInt("nb_relances"),
                        rs.getBigDecimal("mon_saldo"), rs.getBigDecimal("mon_decaisse")))
                .list();
    }

    static String sqlARelancer(boolean prisesEnCharge) {
        String condition = prisesEnCharge
                ? " AND a.traite_at IS NOT NULL"
                        + " AND a.traite_at < CURRENT_TIMESTAMP - make_interval(days => :jours) "
                : " AND a.traite_at IS NULL"
                        + " AND a.detecte_at < CURRENT_TIMESTAMP - make_interval(days => :jours) ";
        return "SELECT a.id, a.cod_agencia, a.des_agencia, a.num_credito,"
                + " a.nom_cliente, a.famille, a.reste_capital, a.reste_total, a.fec_cancelacion,"
                + " a.saisi_par, a.nom_saisi_par,"
                + " (SELECT TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,''))"
                + "    FROM users u WHERE u.user_id = a.traite_par_user_id) AS traite_par,"
                + " EXTRACT(DAY FROM (CURRENT_TIMESTAMP"
                + "          - COALESCE(a.traite_at, a.detecte_at)))::BIGINT AS jours_depuis,"
                + " a.nb_relances, a.mon_saldo, a.mon_decaisse"
                + " FROM credit_cloture_anomalie a"
                + " WHERE a.corrige_at IS NULL"
                + "   AND a.volet = :volet"
                + "   AND a.a_traiter "
                + condition
                + "   AND (a.derniere_relance_at IS NULL"
                + "        OR a.derniere_relance_at < CURRENT_TIMESTAMP"
                + "           - make_interval(days => :intervalle))"
                + " ORDER BY a.reste_total DESC NULLS LAST";
    }

    /** Inscrit le rappel : la ligne ne sera pas reprise avant l'intervalle. */
    public void marquerRelancees(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbcClient.sql("UPDATE credit_cloture_anomalie"
                        + " SET derniere_relance_at = CURRENT_TIMESTAMP, nb_relances = nb_relances + 1"
                        + " WHERE id IN (:ids)")
                .param("ids", List.copyOf(ids)).update();
    }

    /**
     * La cle SAF d'une anomalie, pour aller chercher son dossier dans SAF : agence, numero, et
     * en troisieme position le volet, qui dit quelle regle rejouer sur le dossier.
     */
    public java.util.Optional<String[]> cle(Long id) {
        return jdbcClient.sql("SELECT cod_agencia, num_credito, volet FROM credit_cloture_anomalie WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new String[]{rs.getString("cod_agencia"),
                        String.valueOf(rs.getLong("num_credito")), volet(rs.getString("volet"))})
                .optional();
    }

    // ==================== Suivi de prise en charge ====================

    /** Qui s'en occupe et depuis quand. Digi n'ecrit pas dans SAF. */
    public int marquerTraite(Long id, Long userId, String commentaire) {
        return jdbcClient.sql("""
                        UPDATE credit_cloture_anomalie
                           SET traite_par_user_id = :userId, traite_at = CURRENT_TIMESTAMP,
                               commentaire = :commentaire
                         WHERE id = :id
                        """)
                .param("id", id).param("userId", userId)
                .param("commentaire", commentaire == null || commentaire.isBlank() ? null
                        : commentaire.trim().substring(0, Math.min(500, commentaire.trim().length())))
                .update();
    }

    /** Retire la marque de suivi : l'anomalie retourne « a traiter ». */
    public int annulerTraite(Long id) {
        return jdbcClient.sql("""
                        UPDATE credit_cloture_anomalie
                           SET traite_par_user_id = NULL, traite_at = NULL, commentaire = NULL
                         WHERE id = :id
                        """).param("id", id).update();
    }

    private JdbcClient.StatementSpec parametres(JdbcClient.StatementSpec spec, CreditClotureResteDuDto c,
                                                boolean aTraiter) {
        return spec.param("codAgencia", c.getCodAgencia()).param("numCredito", c.getNumCredito())
                .param("codCliente", c.getCodCliente()).param("nomCliente", c.getNomCliente())
                .param("desAgencia", c.getDesAgencia()).param("tipCredito", c.getTipCredito())
                .param("monCredito", c.getMonCredito())
                .param("fecApertura", c.getFecApertura()).param("fecVencimiento", c.getFecVencimiento())
                .param("fecCancelacion", c.getFecCancelacion())
                .param("idCuenta", c.getIdCuenta()).param("nbEcheances", c.getNbEcheances())
                .param("resteCapital", c.getResteCapital()).param("resteInterets", c.getResteInterets())
                .param("resteAutres", c.getResteAutres()).param("resteTotal", c.getResteTotal())
                .param("capitalPaye", c.getCapitalPaye()).param("nbPaiements", c.getNbPaiements())
                .param("typeDerniereOp", c.getTypeDerniereOp())
                .param("dateDerniereOp", c.getDateDerniereOp())
                .param("montantDerniereOp", c.getMontantDerniereOp())
                .param("agenceDerniereOp", c.getAgenceDerniereOp())
                .param("prelevementDu", c.getPrelevementDu())
                .param("prelevementPaye", c.getPrelevementPaye())
                .param("creditSuivant", c.getCreditSuivant())
                .param("soldeCompteRemb", c.getSoldeCompteRemb())
                .param("famille", c.getFamille())
                .param("prelevementPartiel", c.isPrelevementPartiel())
                .param("recuperableSurCompte", c.isRecuperableSurCompte())
                .param("aTraiter", aTraiter)
                .param("saisiPar", c.getSaisiPar()).param("nomSaisiPar", c.getNomSaisiPar())
                .param("dateSaisie", c.getDateSaisie())
                .param("agentCredit", c.getAgentCredit()).param("nomAgentCredit", c.getNomAgentCredit())
                .param("volet", volet(c.getVolet())).param("indEstado", c.getIndEstado())
                .param("monSaldo", c.getMonSaldo()).param("nbLignesPlan", c.getNbLignesPlan())
                .param("nbEcheancesPrevues", c.getNbEcheancesPrevues())
                .param("capitalOuvert", c.getCapitalOuvert())
                .param("derniereEcheance", c.getDerniereEcheance())
                .param("derniereFermeture", c.getDerniereFermeture())
                .param("monDecaisse", c.getMonDecaisse())
                .param("capitalMouvements", c.getCapitalMouvements())
                .param("dernierRecu", c.getDernierRecu())
                .param("typeDernierRecu", c.getTypeDernierRecu())
                .param("capitalPlanFerme", c.getCapitalPlanFerme());
    }
}
