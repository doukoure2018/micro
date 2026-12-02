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
    @DisplayName("un membre deja corrige et valide dans SAF est refuse, et le refus dit depuis quand")
    void dejaCorrige() {
        assertEquals("Membre déjà corrigé et validé dans SAF le 26/08/2026",
                CorrectionLotService.refusDejaCorrige(LocalDate.of(2026, 8, 26)));
        assertEquals("Membre déjà corrigé et validé dans SAF", CorrectionLotService.refusDejaCorrige(null));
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
}
