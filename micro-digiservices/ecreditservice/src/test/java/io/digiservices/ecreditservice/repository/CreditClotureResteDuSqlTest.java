package io.digiservices.ecreditservice.repository;

import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Filtres;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Garde-fou sur les requetes de la page des credits clotures avec reste du, construites par
 * morceaux selon les filtres. Meme piege, meme test que {@link CompteMalAdosseSqlTest} : un
 * fragment concatene a la fin d'un bloc de texte Java perd l'espace qui le separait du mot
 * precedent, et {@code WHERE """ + FRAGMENT} devient « WHEREa_traiter ». Seule l'execution le
 * revele ; ce test le cherche dans toutes les combinaisons de filtres de l'ecran.
 */
class CreditClotureResteDuSqlTest {

    /** Un caractere de mot suivi d'un mot-cle : « ) tWHERE ». */
    private static final Pattern AVANT = Pattern.compile(
            "[A-Za-z0-9_](WHERE|FROM|SELECT|GROUP BY|ORDER BY|HAVING|AND|OR|LIMIT|FILTER)\\b");
    /** Un mot-cle suivi d'un caractere de mot : « WHEREa_traiter ». AND, OR, AS exclus (ANDROID, ORDER, ASC). */
    private static final Pattern APRES = Pattern.compile(
            "\\b(WHERE|FROM|SELECT|GROUP BY|ORDER BY|HAVING|LIMIT|FILTER|JOIN|SET)[A-Za-z0-9_]");

    @Test
    @DisplayName("le garde-fou attrape bien les deux formes de la faute")
    void leGardeFouAttrapeLesDeuxFormes() {
        assertTrue(AVANT.matcher("SELECT 1 FROM (SELECT 1) tWHERE x = 1").find());
        assertTrue(APRES.matcher("count(*) FILTER (WHEREa_traiter)").find());
        assertTrue(!AVANT.matcher("ORDER BY reste_total DESC LIMIT 10").find()
                && !APRES.matcher("ORDER BY reste_total DESC LIMIT 10").find());
    }

    @Test
    @DisplayName("les compteurs et les trois synthèses n'ont aucun mot-cle colle")
    void lesAgregatsSontBienFormes() {
        verifier("compteurs", CreditClotureResteDuRepository.SQL_COMPTEURS);
        verifier("par famille", CreditClotureResteDuRepository.sqlGroupes("famille", "famille", null));
        verifier("par agence", CreditClotureResteDuRepository.sqlGroupes(
                "cod_agencia", "cod_agencia", "COALESCE(max(des_agencia), '')"));
        verifier("par usager", CreditClotureResteDuRepository.sqlGroupes(
                "COALESCE(saisi_par, '(inconnu)')", "COALESCE(saisi_par, '(inconnu)')",
                "COALESCE(max(nom_saisi_par), '')"));
    }

    @Test
    @DisplayName("la liste est bien formee pour toutes les combinaisons de filtres")
    void laListeEstBienFormee() {
        List<String> fautes = new ArrayList<>();
        for (Filtres f : combinaisons()) {
            String sql = CreditClotureResteDuRepository.sqlLignes(f);
            for (Pattern p : List.of(AVANT, APRES)) {
                Matcher m = p.matcher(sql);
                while (m.find()) {
                    fautes.add(f + " : « " + extrait(sql, m.start(), m.end()) + " »");
                }
            }
            String compte = "SELECT count(*) FROM credit_cloture_anomalie WHERE " + CreditClotureResteDuRepository.filtre(f);
            for (Pattern p : List.of(AVANT, APRES)) {
                Matcher m = p.matcher(compte);
                while (m.find()) {
                    fautes.add("compte " + f + " : « " + extrait(compte, m.start(), m.end()) + " »");
                }
            }
        }
        if (!fautes.isEmpty()) {
            fail("Mot-cle SQL colle au token precedent :\n  - " + String.join("\n  - ", fautes));
        }
    }

    @Test
    @DisplayName("les deux requetes de relance sont bien formees et ne relancent que les cas a traiter")
    void lesRequetesDeRelanceSontBienFormees() {
        for (boolean prises : new boolean[]{true, false}) {
            String sql = CreditClotureResteDuRepository.sqlARelancer(prises);
            verifier("relance (prises=" + prises + ")", sql);
            assertTrue(sql.contains("derniere_relance_at IS NULL"),
                    "une ligne jamais relancee doit entrer dans le perimetre");
            assertTrue(sql.contains("make_interval(days => :intervalle)"),
                    "une ligne relancee recemment doit etre ecartee, sinon le courriel se repete");
            assertTrue(sql.contains("a.a_traiter"), "on ne relance que les cas a traiter");
        }
    }

    @Test
    @DisplayName("le filtre par defaut ne retient que les lignes ouvertes et a traiter ; « tout » leve la restriction")
    void leFiltreParDefaut() {
        String defaut = CreditClotureResteDuRepository.filtre(
                new Filtres(null, null, null, null, null, false, false, false));
        assertTrue(defaut.contains("corrige_at IS NULL"), "les lignes closes doivent etre exclues");
        assertTrue(defaut.contains("a_traiter"), "seuls les cas a traiter par defaut");

        String tout = CreditClotureResteDuRepository.filtre(
                new Filtres(null, null, null, null, null, false, false, true));
        assertTrue(!tout.contains("a_traiter"), "« tout le stock » doit lever la restriction");

        String recuperables = CreditClotureResteDuRepository.filtre(
                new Filtres(null, null, null, null, null, true, false, true));
        assertTrue(recuperables.contains("recuperable_sur_compte"), "le filtre « recuperables » doit porter");
    }

    @Test
    @DisplayName("chaque lecture du journal est bornee par le volet : un volet ne voit jamais les lignes de l'autre")
    void toutEstBorneParLeVolet() {
        assertTrue(CreditClotureResteDuRepository.SQL_COMPTEURS.contains("volet = :volet"), "compteurs");
        assertTrue(CreditClotureResteDuRepository.sqlGroupes("famille", "famille", null).contains("volet = :volet"),
                "syntheses");
        for (Filtres f : combinaisons()) {
            assertTrue(CreditClotureResteDuRepository.filtre(f).contains("volet = :volet"), "liste : " + f);
        }
        for (boolean prises : new boolean[]{true, false}) {
            assertTrue(CreditClotureResteDuRepository.sqlARelancer(prises).contains("a.volet = :volet"), "relance");
        }
        assertTrue("CLOTURE".equals(CreditClotureResteDuRepository.volet(null))
                        && "CLOTURE".equals(CreditClotureResteDuRepository.volet(" ")),
                "sans volet, c'est CLOTURE : les lignes d'avant V244 et les appels de l'ancien ecran");
    }

    private static List<Filtres> combinaisons() {
        List<Filtres> liste = new ArrayList<>();
        for (boolean corriges : new boolean[]{false, true}) {
            for (boolean tout : new boolean[]{false, true}) {
                for (boolean recup : new boolean[]{false, true}) {
                    liste.add(new Filtres(null, null, null, null, null, recup, corriges, tout));
                    liste.add(new Filtres("CLOTURE", "CAPITAL_NON_REMBOURSE", "351", "MLSIDIBE", "DIALLO", recup, corriges, tout));
                    liste.add(new Filtres("SANS_ECHEANCIER", "PLAN_AMPUTE", "558", null, "551319", recup, corriges, tout));
                    liste.add(new Filtres("CAPITAL_NON_ENCAISSE", "ECHEANCE_NON_ENCAISSEE", "102", null, "522014", recup, corriges, tout));
                    liste.add(new Filtres(null, null, null, null, "502515", recup, corriges, tout));
                }
            }
        }
        return liste;
    }

    private static void verifier(String quoi, String sql) {
        for (Pattern p : List.of(AVANT, APRES)) {
            Matcher m = p.matcher(sql);
            assertTrue(!m.find(), () -> quoi + " colle un mot-cle : « "
                    + extrait(sql, m.start(), m.end()) + " »");
        }
    }

    private static String extrait(String sql, int debut, int fin) {
        return sql.substring(Math.max(0, debut - 20), Math.min(sql.length(), fin + 10)).replace("\n", " ");
    }
}
