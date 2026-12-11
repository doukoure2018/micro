package io.digiservices.ecreditservice.service;

import io.digiservices.ecreditservice.utils.CorrectionLotFichier;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Les lots de corrections importes par le DA (V230).
 *
 * <p>Ce qui est protege ici : un numero saisi comme nombre dans Excel est lu en chiffres ; la
 * colonne des membres est trouvee avec ou sans en-tete ; un membre d'une autre agence est
 * refuse ; les paliers de retard sont ceux arretes le 02/12/2026 ; aucune date de fin n'est
 * annoncee quand rien n'a ete valide de la semaine ; et le message qui ferme l'import dit
 * combien de fiches restent et ou.</p>
 */
class CorrectionLotTest {

    private static final Map<String, Object> PALIERS = Map.of("joursSurveiller", 15, "pctSurveiller", 50,
            "joursRetard", 30, "joursCritique", 45);

    private static byte[] classeur(Object[]... lignes) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet f = wb.createSheet("Liste");
            for (int r = 0; r < lignes.length; r++) {
                Row ligne = f.createRow(r);
                for (int c = 0; c < lignes[r].length; c++) {
                    Object v = lignes[r][c];
                    if (v instanceof Number n) {
                        ligne.createCell(c).setCellValue(n.doubleValue());
                    } else if (v != null) {
                        ligne.createCell(c).setCellValue(String.valueOf(v));
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("le fichier : en-tete reconnu, numero saisi comme nombre lu en chiffres, nom et observation repris")
    void lectureAvecEntete() throws Exception {
        byte[] fichier = classeur(
                new Object[]{"Liste des fiches à corriger — agence de Telimelé"},
                new Object[]{"N°", "Nom et prénom", "Numéro de membre", "Anomalie constatée"},
                new Object[]{1, "BAH Aissatou", 20100012345L, "Date de naissance manquante"},
                new Object[]{2, "DIALLO Mamadou", "201 000 54321", null},
                new Object[]{3, "Ligne sans numéro", null, "x"});
        List<CorrectionLotFichier.Ligne> lignes = CorrectionLotFichier.lire(new ByteArrayInputStream(fichier));
        assertEquals(2, lignes.size(), "la ligne sans numero est ignoree");
        assertEquals("20100012345", CorrectionLotFichier.normaliser(lignes.get(0).membre()), "pas de notation scientifique");
        assertEquals("BAH Aissatou", lignes.get(0).nom());
        assertEquals("Date de naissance manquante", lignes.get(0).observation());
        assertEquals(3, lignes.get(0).numero(), "le numero de ligne est celui d'Excel");
        assertEquals("20100054321", CorrectionLotFichier.normaliser(lignes.get(1).membre()), "espaces retires");
    }

    @Test
    @DisplayName("le fichier : sans en-tete, la colonne des numeros a onze chiffres est trouvee")
    void lectureSansEntete() throws Exception {
        byte[] fichier = classeur(new Object[]{"BAH", "20100012345"}, new Object[]{"SOW", "20100099999"});
        List<CorrectionLotFichier.Ligne> lignes = CorrectionLotFichier.lire(new ByteArrayInputStream(fichier));
        assertEquals(2, lignes.size(), "la premiere ligne est une donnee, pas un en-tete");
        assertEquals("20100099999", lignes.get(1).membre());
        assertThrows(IllegalArgumentException.class,
                () -> CorrectionLotFichier.lire(new ByteArrayInputStream(classeur(new Object[]{"a", "b"}))));
        assertThrows(IllegalArgumentException.class,
                () -> CorrectionLotFichier.lire(new ByteArrayInputStream("pas un classeur".getBytes())));
    }

    @Test
    @DisplayName("une ligne : onze chiffres, et un point de service de l'agence du DA")
    void formeEtAgence() {
        Set<String> telimele = Set.of("201", "202");
        assertNull(CorrectionLotService.refusDeForme("20100012345", telimele));
        assertTrue(CorrectionLotService.refusDeForme("2010001234", telimele).contains("11 chiffres"));
        assertTrue(CorrectionLotService.refusDeForme("95100012345", telimele).contains("autre agence"));
    }

    @Test
    @DisplayName("un membre deja corrige est refuse si le fichier ne montre plus rien, et le refus dit depuis quand")
    void dejaCorrige() {
        assertEquals("Membre déjà corrigé et validé dans SAF le 26/08/2026 ; le fichier ne montre plus aucun champ vide",
                CorrectionLotService.refusDejaCorrige(LocalDate.of(2026, 8, 26), true));
        assertTrue(CorrectionLotService.refusDejaCorrige(null, false)
                .startsWith("Membre déjà corrigé et validé dans SAF ; pour le reprendre, importez l'export complet de la BI"));
    }

    @Test
    @DisplayName("l'export de la BI : CODE CLIENT est la colonne des membres, et une cellule vide est une anomalie")
    void formatBi() throws Exception {
        Object[] entete = {"NBRE CLIENTS", "POINTS DE SERVICE", "DATE ADHESION", "CODE CLIENT", "NOM CLIENT",
                "DATE NAISSANCE", "TEL 1", "TEL 2", "TEL 3", "PIECE IDENTITE", "NUMERO PIECE IDENTITE",
                "DATE EXPIRATION PI", "PROFESSION", "SECTEUR ACTIVITE", "SOUS SECTEUR ACTIVITE"};
        byte[] fichier = classeur(entete,
                new Object[]{1, "KALOUM", "19/01/2026", "95100282152", "ABOUBACAR KEITA", "06/01/1956", "621995393",
                        "", "", "N° CARTE D'ELECTEUR", "15601CK", "31/12/2027", "MILLITAIRE", "", ""},
                new Object[]{1, "MADINA", "25/03/2026", "95500208699", "DIALLO", "05/05/1998", "611114670",
                        "", "", "N° CARTE D'ELECTEUR", "378001", "", "COMERCANT", "COMMERCE DE GROS", "AGRUME"},
                new Object[]{1, "MATOTO", "03/09/2026", "95200360578", "KEIRA", "", "623169221",
                        "", "", "N° PASSEPORT", "220101", "11/08/2031", "COMERCANT", "COMMERCE DE GROS", "AGRUME"},
                new Object[]{1, "MATOTO", "03/09/2026", "95200360579", "SANS ANOMALIE", "01/01/1990", "623169221",
                        "", "", "N° PASSEPORT", "220102", "11/08/2031", "COMERCANT", "COMMERCE DE GROS", "AGRUME"},
                new Object[]{"Filtres appliqués : AGENCE est KALOUM"});
        List<CorrectionLotFichier.Ligne> lues = CorrectionLotFichier.lire(new ByteArrayInputStream(fichier));
        assertEquals(4, lues.size(), "la ligne des filtres de la BI n'est pas un membre");
        assertEquals("95100282152", lues.get(0).membre());
        assertEquals("ABOUBACAR KEITA", lues.get(0).nom());
        assertEquals(List.of("SECTEUR"), lues.get(0).anomalies(), "secteur et sous-secteur vides = une seule anomalie");
        assertEquals(List.of("EXPIRATION"), lues.get(1).anomalies());
        assertEquals(List.of("NAISSANCE"), lues.get(2).anomalies());
        assertEquals(List.of(), lues.get(3).anomalies(), "TEL 2 et TEL 3 vides ne sont pas des anomalies");
        assertEquals("À corriger : date d'expiration de la pièce d'identité",
                CorrectionLotService.observation(null, lues.get(1).anomalies()));
        assertEquals("vu au guichet", CorrectionLotService.observation("vu au guichet", lues.get(1).anomalies()));
    }

    @Test
    @DisplayName("une simple liste de numeros ne dit rien des anomalies")
    void listeSimple() throws Exception {
        List<CorrectionLotFichier.Ligne> lues = CorrectionLotFichier.lire(new ByteArrayInputStream(
                classeur(new Object[]{"Numéro de membre"}, new Object[]{"95100282152"})));
        assertNull(lues.get(0).anomalies());
        assertNull(CorrectionLotService.observation(null, null));
    }

    @Test
    @DisplayName("l'activite 199 est refusee : la BI la lit comme un secteur non renseigne")
    void activiteInterdite() {
        assertTrue(CorrectionLotService.refusActivite("199").contains("A NE PAS UTILISER"));
        assertTrue(CorrectionLotService.refusActivite(" 199 ").contains("199"));
        assertNull(CorrectionLotService.refusActivite("102"));
        assertNull(CorrectionLotService.refusActivite(null));
    }

    @Test
    @DisplayName("un champ signale vide par l'import et reste vide bloque la correction, et seulement celui-la")
    void anomaliesRestantes() {
        String refus = CorrectionLotService.refusAnomaliesRestantes("EXPIRATION,NAISSANCE", true, true, true, true, false, true);
        assertTrue(refus.endsWith("Il reste à renseigner : date d'expiration de la pièce d'identité."), refus);
        assertNull(CorrectionLotService.refusAnomaliesRestantes("EXPIRATION,NAISSANCE", true, true, true, true, true, true));
        assertNull(CorrectionLotService.refusAnomaliesRestantes("SECTEUR", false, false, false, false, false, false),
                "le secteur est tenu par la regle de l'activite 199");
        assertNull(CorrectionLotService.refusAnomaliesRestantes(null, false, false, false, false, false, false),
                "hors lot, ou fichier sans colonnes : rien n'est exige");
    }

    @Test
    @DisplayName("les paliers : a surveiller a J+15 sous 50 %, en retard a J+30, critique a J+45")
    void paliers() {
        assertEquals("A_L_HEURE", CorrectionLotService.etat(14, 0, 1, PALIERS));
        assertEquals("A_SURVEILLER", CorrectionLotService.etat(15, 49.9, 1, PALIERS));
        assertEquals("A_L_HEURE", CorrectionLotService.etat(20, 50, 1, PALIERS), "a mi-chemin a J+20 : a l'heure");
        assertEquals("EN_RETARD", CorrectionLotService.etat(30, 99, 1, PALIERS), "non termine a J+30, quel que soit l'avancement");
        assertEquals("CRITIQUE", CorrectionLotService.etat(45, 10, 1, PALIERS));
        assertEquals("TERMINE", CorrectionLotService.etat(90, 100, 0, PALIERS), "plus aucun lot ouvert");
    }

    @Test
    @DisplayName("la fin prevue : le reste au rythme de la semaine, et aucune date quand rien n'avance")
    void finPrevue() {
        LocalDate j = LocalDate.of(2026, 12, 2);
        assertEquals(LocalDate.of(2027, 1, 21), CorrectionLotService.finPrevue(150, 3, j), "150 fiches a 3 par jour : 50 jours");
        assertEquals(j.plusDays(4), CorrectionLotService.finPrevue(10, 3, j), "arrondi au jour superieur");
        assertNull(CorrectionLotService.finPrevue(150, 0, j), "rien valide de la semaine : pas de date");
        assertNull(CorrectionLotService.finPrevue(0, 5, j), "rien ne reste");
    }

    @Test
    @DisplayName("une ligne du tableau : restantes, avancement, jours, rythme, fin prevue, etat")
    void ligneDuTableau() {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("importees", 500L);
        l.put("validees", 180L);
        l.put("ecartees", 20L);
        l.put("ouvertes", 500L);
        l.put("ouvertesTerminees", 200L);
        l.put("validees7j", 21L);
        l.put("lotsOuverts", 1L);
        l.put("plusAncienImport", "2026-11-12 09:30:00");
        CorrectionLotService.completer(l, PALIERS, LocalDate.of(2026, 12, 2));
        assertEquals(300L, l.get("restantes"));
        assertEquals(40.0, l.get("avancement"));
        assertEquals(20L, l.get("jours"));
        assertEquals(3.0, l.get("rythme"));
        assertEquals(LocalDate.of(2027, 3, 12), l.get("finPrevue"), "300 fiches a 3 par jour");
        assertEquals("A_SURVEILLER", l.get("etat"), "J+20 a 40 %");
    }

    @Test
    @DisplayName("l'import ferme dit combien de fiches restent, et ou")
    void blocage() {
        String m = CorrectionLotService.messageBlocage(List.of(
                Map.of("libelle", "SAMAYAH", "importees", 300L, "restantes", 92L),
                Map.of("libelle", "TELIMELE", "importees", 200L, "restantes", 45L)));
        assertTrue(m.startsWith("137 fiche(s) restent à traiter sur 500, dont 92 à SAMAYAH"), m);
        assertNull(CorrectionLotService.messageBlocage(List.of(Map.of("libelle", "X", "importees", 10L, "restantes", 0L))));
    }

    @Test
    @DisplayName("fichier non filtre : le compte rendu le dit des que plus de la moitie des membres sont conformes")
    void avertissementFichierNonFiltre() {
        // Cas de MALEYAH : le DA exporte toute la liste, sans le filtre « au moins un critere en anomalie »
        String a = CorrectionLotService.avertissement(true, 500, 420);
        assertNotNull(a);
        assertTrue(a.startsWith("420 membre(s) sur 500 sont conformes dans SAF"), a);
        assertTrue(a.contains("Au moins un critère en anomalie"), a);

        assertNull(CorrectionLotService.avertissement(true, 500, 30), "quelques conformes : rien a signaler");
        assertNull(CorrectionLotService.avertissement(true, 0, 0));
        String repli = CorrectionLotService.avertissement(false, 0, 0);
        assertTrue(repli.contains("n'a pas pu être lue"), "SAF illisible : le DA sait que rien n'a ete controle : " + repli);
    }

    @Test
    @DisplayName("membre conforme dans SAF : ecarte, avec la date de sa correction s'il avait deja ete corrige")
    void refusConforme() {
        assertEquals("Membre conforme dans SAF : aucune anomalie à corriger", CorrectionLotService.refusConforme(null));
        assertTrue(CorrectionLotService.refusConforme(LocalDate.of(2026, 12, 3)).endsWith("(corrigé et validé le 03/12/2026)"));
    }

    @Test
    @DisplayName("les anomalies que seul SAF montre ont un libelle pour l'agent")
    void libellesDesAnomaliesSaf() {
        assertEquals("À corriger : téléphone, date de naissance invraisemblable",
                CorrectionLotService.observation(null, List.of("AGE", "TELEPHONE")));
    }

    @Test
    @DisplayName("verdict : un lot jeune qui n avance pas est en retard, meme loin du palier d age")
    void verdictFondeSurLeRythme() {
        // Reseau au 06/12/2026 : 4 437 restantes a J+3, 29 validees -> il en faut 164 par jour
        Double necessaire = CorrectionLotService.rythmeNecessaire(4437, 3L, 30);
        assertEquals(164.3, Math.round(necessaire * 10) / 10.0);
        assertEquals("TRES_EN_RETARD", CorrectionLotService.verdict(5, 4437, 3L, 30, 190, 9.7, necessaire));
        assertEquals("EN_RETARD", CorrectionLotService.verdict(5, 4437, 3L, 30, 190, 90, necessaire));
        assertEquals("DANS_LES_TEMPS", CorrectionLotService.verdict(5, 4437, 3L, 30, 190, 170, necessaire));
        // Basse Guinee : 1 023 fiches importees la veille, aucune saisie
        assertEquals("PAS_DEMARRE", CorrectionLotService.verdict(1, 1023, 1L, 30, 0, 0, 35.3));
        assertEquals("IMPORTE_AUJOURDHUI", CorrectionLotService.verdict(1, 500, 0L, 30, 0, 0, 16.7));
        assertEquals("DELAI_DEPASSE", CorrectionLotService.verdict(1, 40, 31L, 30, 300, 5, CorrectionLotService.rythmeNecessaire(40, 31L, 30)));
        assertEquals("TERMINE", CorrectionLotService.verdict(0, 0, 12L, 30, 100, 3, 0.0));
        assertNull(CorrectionLotService.rythmeNecessaire(40, 30L, 30), "delai atteint : plus de rythme qui rattrape");
    }

    @Test
    @DisplayName("rythme : les validations d un lot de trois jours se divisent par trois, pas par sept")
    void rythmeSurLAgeDuLot() {
        Map<String, Object> parametres = Map.of("joursSurveiller", 15, "pctSurveiller", 50, "joursRetard", 30, "joursCritique", 45);
        Map<String, Object> l = new LinkedHashMap<>(Map.of("importees", 4467L, "validees", 29L, "ecartees", 1L, "aValider", 145L,
                "rejetees", 16L, "validees7j", 29L, "ouvertes", 4467L, "ouvertesTerminees", 30L, "lotsOuverts", 5L));
        l.put("plusAncienImport", "2026-12-03 09:00:00");
        Map<String, Object> r = CorrectionLotService.completer(l, parametres, LocalDate.of(2026, 12, 6));
        assertEquals(9.7, r.get("rythme"));
        assertEquals(164.3, r.get("rythmeNecessaire"));
        assertEquals("TRES_EN_RETARD", r.get("verdict"));
        assertEquals("A_L_HEURE", r.get("etat"), "les paliers d age, base des relances, ne changent pas");
    }

    @Test
    @DisplayName("une agence qui a fini son lot reste TERMINE ; une agence sans lot dans la fenetre est PAS_D_IMPORT (MAMOU, 11/12/2026)")
    void agenceTermineeEtAgenceSansImport() {
        Map<String, Object> parametres = Map.of("joursSurveiller", 15, "pctSurveiller", 50, "joursRetard", 30, "joursCritique", 45);
        // MAMOU : 129 fiches toutes validees, lot termine, aucun lot ouvert
        Map<String, Object> mamou = new LinkedHashMap<>(Map.of("importees", 129L, "validees", 129L, "ecartees", 0L,
                "validees7j", 118L, "ouvertes", 0L, "ouvertesTerminees", 0L, "lotsOuverts", 0L));
        CorrectionLotService.completer(mamou, parametres, LocalDate.of(2026, 12, 11));
        assertEquals("TERMINE", mamou.get("verdict"));
        assertEquals("TERMINE", mamou.get("etat"));
        assertEquals(0L, mamou.get("restantes"));
        assertEquals(100.0, mamou.get("avancement"));
        assertNull(mamou.get("jours"), "pas de lot ouvert : pas d age");
        // BEYLA : ligne du referentiel sans aucune fiche
        Map<String, Object> beyla = new LinkedHashMap<>(Map.of("importees", 0L, "lotsOuverts", 0L));
        CorrectionLotService.completer(beyla, parametres, LocalDate.of(2026, 12, 11));
        assertEquals("PAS_D_IMPORT", beyla.get("verdict"));
        assertEquals("PAS_D_IMPORT", beyla.get("etat"));
        assertEquals(0.0, beyla.get("avancement"));
    }
}
