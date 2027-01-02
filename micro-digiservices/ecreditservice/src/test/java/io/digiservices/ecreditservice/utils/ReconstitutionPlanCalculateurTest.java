package io.digiservices.ecreditservice.utils;

import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La reconstitution d'un plan, sur des credits construits a la main. La concordance avec le
 * script V3.7 de la DSIG, elle, se verifie sur une base SQL Server (voir la fiche du chantier).
 */
class ReconstitutionPlanCalculateurTest {

    private static final LocalDate AUJOURDHUI = LocalDate.of(2027, 1, 1);
    private static final List<String> COLONNES = List.of("COD_EMPRESA", "COD_AGENCIA", "NUM_CREDITO", "NUM_CUOTA",
            "FEC_CUOTA", "FEC_REAL_CUOTA", "DIA_PAGO", "TIP_CUOTA", "FEC_CANCELACION", "FEC_ULT_PAGO_MORA", "FEC_PRORROGA",
            "MON_CUOTA", "MON_PRINCIPAL", "MON_INT", "MON_COMISION", "SAL_PRINCIPAL", "SAL_INT", "SAL_COMISION",
            "SAL_CREDITO", "TAS_INT", "NUM_RECIBO", "DIA_INT", "DIA_PENDIENTES_INT", "MON_POLIZA", "SAL_POLIZA",
            "TIP_COMISION", "POR_COMISION", "DIA_PRINCIPAL", "DIA_PENDIENTES_PRINCIPAL", "DIA_COMISION",
            "DIA_PENDIENTES_COMISION", "PER_CUOTA", "PER_INT", "PER_COMISION", "IND_ESTADO", "MON_AHORRO");
    private static final List<String> DATES = List.of("FEC_CUOTA", "FEC_REAL_CUOTA", "FEC_CANCELACION",
            "FEC_ULT_PAGO_MORA", "FEC_PRORROGA");
    private static final List<String> TEXTES = List.of("COD_EMPRESA", "DIA_PAGO", "TIP_CUOTA", "NUM_RECIBO",
            "TIP_COMISION", "PER_CUOTA", "PER_INT", "PER_COMISION", "IND_ESTADO");

    // ------------------------------------------------------------------ fabrique

    private static PlanCreditSafDto credit(String tipCuota, String calendrier, String per, String montant, String solde,
                                           String taux, int cantCuotas, LocalDate ouverture, LocalDate terme) {
        Map<String, String> types = new LinkedHashMap<>();
        for (String c : COLONNES) {
            types.put(c, DATES.contains(c) ? "D" : TEXTES.contains(c) ? "T" : "N");
        }
        return PlanCreditSafDto.builder()
                .nbCredits(1).codEmpresa("00000").codAgencia("419").numCredito(487456L).codCliente("C1")
                .tipCredito("7").indEstado("D").monCredito(new BigDecimal(montant)).monSaldo(new BigDecimal(solde))
                .tasaInteres(new BigDecimal(taux)).cantCuotas(cantCuotas).perCuota(per).tipCuota(tipCuota)
                .tipCalendario(calendrier).plazoCredito(360).fecApertura(ouverture).fecVencimiento(terme)
                .colonnes(COLONNES).typesColonnes(types).lignes(new ArrayList<>()).mouvements(new ArrayList<>())
                .nbDeclencheurs(0).nbColonnesAuto(0).luLe(LocalDateTime.of(2027, 1, 1, 9, 0))
                .build();
    }

    /** Une ligne du plan actuel ; {@code paye} non null = echeance fermee, payee ce jour-la. */
    private static void ligne(PlanCreditSafDto c, int num, LocalDate date, String capital, String interets,
                              String salCredito, LocalDate paye, String recu) {
        Map<String, String> l = new LinkedHashMap<>();
        for (String col : COLONNES) {
            l.put(col, null);
        }
        l.put("COD_EMPRESA", "00000");
        l.put("COD_AGENCIA", c.getCodAgencia());
        l.put("NUM_CREDITO", String.valueOf(c.getNumCredito()));
        l.put("NUM_CUOTA", String.valueOf(num));
        l.put("FEC_CUOTA", date.atStartOfDay().toString());
        l.put("FEC_REAL_CUOTA", date.atStartOfDay().toString());
        l.put("DIA_PAGO", String.format("%02d", date.getDayOfMonth()));
        l.put("TIP_CUOTA", c.getTipCuota());
        BigDecimal cap = new BigDecimal(capital);
        BigDecimal in = new BigDecimal(interets);
        l.put("MON_CUOTA", cap.add(in).toPlainString());
        l.put("MON_PRINCIPAL", capital);
        l.put("MON_INT", interets);
        l.put("SAL_PRINCIPAL", paye != null || num == 0 ? "0.00" : capital);
        l.put("SAL_INT", paye != null || num == 0 ? "0.00" : interets);
        l.put("SAL_CREDITO", salCredito);
        l.put("TAS_INT", c.getTasaInteres().toPlainString());
        l.put("NUM_RECIBO", recu == null ? " " : recu);
        l.put("FEC_CANCELACION", paye == null ? null : paye.atStartOfDay().toString());
        for (String col : List.of("MON_COMISION", "SAL_COMISION", "DIA_PENDIENTES_INT", "MON_POLIZA", "SAL_POLIZA",
                "POR_COMISION", "DIA_PENDIENTES_PRINCIPAL", "DIA_COMISION", "DIA_PENDIENTES_COMISION", "MON_AHORRO")) {
            l.put(col, "0");
        }
        l.put("DIA_INT", num == 0 ? "0" : "30");
        l.put("DIA_PRINCIPAL", num == 0 ? "0" : "30");
        l.put("TIP_COMISION", "A");
        l.put("PER_CUOTA", c.getPerCuota());
        l.put("PER_INT", c.getPerCuota());
        l.put("PER_COMISION", c.getPerCuota());
        l.put("IND_ESTADO", paye != null ? "C" : "A");
        c.getLignes().add(l);
    }

    private static void mouvement(PlanCreditSafDto c, long numero, LocalDate date, String capital, String interets) {
        c.getMouvements().add(PlanCreditSafDto.Mouvement.builder().numMovimiento(numero)
                .fecMovimiento(date.atStartOfDay()).tipTransaccion(4)
                .monPrincipal(new BigDecimal(capital)).monInt(new BigDecimal(interets)).build());
    }

    private static List<String> bloquants(ReconstitutionPlanDto r) {
        return r.getControles().stream().filter(x -> ReconstitutionPlanDto.BLOQUANT.equals(x.getNiveau()))
                .map(ReconstitutionPlanDto.Controle::getControle).toList();
    }

    private static BigDecimal somme(List<ReconstitutionPlanDto.Ligne> lignes,
                                    java.util.function.Function<ReconstitutionPlanDto.Ligne, BigDecimal> champ) {
        return lignes.stream().filter(l -> l.getNumCuota() > 0).map(champ).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 12 M a 36 %, 12 mensualites, ouvert le 16/01/2026 : seule la ligne 0 et la ligne 1 existent. */
    private static PlanCreditSafDto creditJeune() {
        PlanCreditSafDto c = credit("1", "2", "ME", "12000000", "12000000", "36", 12,
                LocalDate.of(2026, 12, 16), LocalDate.of(2027, 12, 16));
        ligne(c, 0, LocalDate.of(2026, 12, 16), "1000000", "0", "12000000", null, null);
        c.getLignes().get(0).put("MON_PRINCIPAL", "0");
        ligne(c, 1, LocalDate.of(2027, 1, 16), "1000000", "360000", "11000000", null, null);
        return c;
    }

    // ------------------------------------------------------------------ essais

    @Test
    @DisplayName("un plan reduit a sa premiere ligne est complete, sans toucher au solde")
    void planIncompletComplete() {
        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(creditJeune(), AUJOURDHUI);

        assertThat(bloquants(r)).isEmpty();
        assertThat(r.isCalculable()).isTrue();
        assertThat(r.getPlanReconstitue()).hasSize(13);
        assertThat(r.getLignesAjoutees()).isEqualTo(11);
        assertThat(r.getEcheancesRetenues()).isEqualTo(12);
        assertThat(r.getEcheancesSelonDuree()).isEqualTo(12);
        assertThat(somme(r.getPlanReconstitue(), ReconstitutionPlanDto.Ligne::getSalPrincipal)).isEqualByComparingTo("12000000");
        assertThat(somme(r.getPlanReconstitue(), ReconstitutionPlanDto.Ligne::getMonPrincipal)).isEqualByComparingTo("12000000");
        // Degressif en 30/360 : 12 M x 36 % x 30 / 360, puis sur 11 M
        ReconstitutionPlanDto.Ligne deux = r.getPlanReconstitue().get(2);
        assertThat(deux.getFecCuota()).isEqualTo(LocalDate.of(2027, 2, 16));
        assertThat(deux.getMonInt()).isEqualByComparingTo("330000.00");
        assertThat(deux.getAction()).isEqualTo("AJOUTEE");
        assertThat(deux.getIndEstado()).isEqualTo("A");
        assertThat(r.getPlanReconstitue().get(12).getFecCuota()).isEqualTo(LocalDate.of(2027, 12, 16));
        // La ligne 1, deja juste, ne change pas ; la ligne 0 non plus
        assertThat(r.getPlanReconstitue().get(1).isModifiee()).isFalse();
        assertThat(r.getPlanReconstitue().get(0).isModifiee()).isFalse();
        // La ligne ajoutee reprend les colonnes techniques de la ligne modele
        Map<String, String> ajoutee = r.getLignesCompletes().get(5);
        assertThat(ajoutee.keySet()).containsExactlyElementsOf(COLONNES);
        assertThat(ajoutee.get("TIP_COMISION")).isEqualTo("A");
        assertThat(ajoutee.get("NUM_RECIBO")).isEqualTo(" ");
        assertThat(ajoutee.get("FEC_CANCELACION")).isNull();
        // Un credit dont la derniere ligne n'est pas echue est signale : SAF completera peut-etre seul
        assertThat(r.getControles()).anyMatch(x -> "Crédit jeune".equals(x.getControle()));
    }

    @Test
    @DisplayName("ce qui est rembourse s'impute de la plus ancienne echeance a la plus recente")
    void remboursementsImputes() {
        PlanCreditSafDto c = credit("1", "2", "ME", "12000000", "10000000", "36", 12,
                LocalDate.of(2026, 1, 16), LocalDate.of(2027, 1, 16));
        ligne(c, 0, LocalDate.of(2026, 1, 16), "1000000", "0", "12000000", null, null);
        c.getLignes().get(0).put("MON_PRINCIPAL", "0");
        ligne(c, 1, LocalDate.of(2026, 2, 16), "1000000", "360000", "11000000", LocalDate.of(2026, 2, 16), "R1");
        ligne(c, 2, LocalDate.of(2026, 3, 16), "1000000", "330000", "10000000", LocalDate.of(2026, 3, 17), "R2");
        mouvement(c, 1, LocalDate.of(2026, 2, 16), "1000000", "360000");
        mouvement(c, 2, LocalDate.of(2026, 3, 17), "1000000", "330000");

        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);

        assertThat(bloquants(r)).isEmpty();
        assertThat(r.getPlanReconstitue()).hasSize(13);
        ReconstitutionPlanDto.Ligne deux = r.getPlanReconstitue().get(2);
        assertThat(deux.getIndEstado()).isEqualTo("C");
        assertThat(deux.getFecCancelacion()).isEqualTo(LocalDate.of(2026, 3, 17));
        assertThat(deux.getNumRecibo()).isEqualTo("R2");
        assertThat(deux.getSalPrincipal()).isEqualByComparingTo("0");
        ReconstitutionPlanDto.Ligne trois = r.getPlanReconstitue().get(3);
        assertThat(trois.getIndEstado()).isEqualTo("A");
        assertThat(trois.getSalPrincipal()).isEqualByComparingTo("1000000");
        assertThat(trois.getSalInt()).isEqualByComparingTo("300000");
        assertThat(somme(r.getPlanReconstitue(), ReconstitutionPlanDto.Ligne::getSalPrincipal)).isEqualByComparingTo("10000000");
        // Dix echeances rouvertes sont deja passees au 01/01/2027 : l'ecran le dit
        assertThat(r.getControles()).anyMatch(x -> "Échéances ouvertes déjà passées".equals(x.getControle())
                && ReconstitutionPlanDto.ATTENTION.equals(x.getNiveau()));
    }

    @Test
    @DisplayName("CANT_CUOTAS fait foi : reecrit a 5 pour 12 mois il bloque, remis a 12 le plan se reconstitue")
    void cantCuotasFaitFoi() {
        // Replique de 419/487456 : 45 M sur 12 mois, CANT_CUOTAS ramene a 5 apres un remboursement anticipe
        PlanCreditSafDto c = credit("1", "2", "ME", "45000000", "29500000", "36", 5,
                LocalDate.of(2025, 1, 16), LocalDate.of(2026, 1, 16));
        ligne(c, 0, LocalDate.of(2025, 1, 16), "9000000", "0", "45000000", null, null);
        c.getLignes().get(0).put("MON_PRINCIPAL", "0");
        ligne(c, 1, LocalDate.of(2025, 2, 16), "3750000", "1350000", "41250000", LocalDate.of(2025, 2, 17), "R1");
        ligne(c, 2, LocalDate.of(2025, 3, 16), "3750000", "1237500", "37500000", LocalDate.of(2025, 3, 17), "R2");
        ligne(c, 3, LocalDate.of(2025, 4, 16), "3750000", "1125000", "33750000", LocalDate.of(2025, 4, 8), "R3");
        ligne(c, 4, LocalDate.of(2025, 5, 16), "3750000", "1012500", "30000000", LocalDate.of(2025, 4, 30), "R4");
        mouvement(c, 1, LocalDate.of(2025, 2, 17), "3750000", "1350000");
        mouvement(c, 2, LocalDate.of(2025, 3, 17), "3750000", "1237500");
        mouvement(c, 3, LocalDate.of(2025, 4, 8), "4000000", "0");
        mouvement(c, 4, LocalDate.of(2025, 4, 30), "4000000", "0");

        ReconstitutionPlanDto reecrit = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);
        assertThat(reecrit.getEcheancesRetenues()).isEqualTo(5);
        assertThat(reecrit.getEcheancesSelonDuree()).isEqualTo(12);
        assertThat(bloquants(reecrit)).contains("Échéances dans la durée du crédit");

        // Une fois CANT_CUOTAS corrige dans SAF, le meme credit se reconstitue
        c.setCantCuotas(12);
        ReconstitutionPlanDto corrige = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);
        assertThat(corrige.getEcheancesRetenues()).isEqualTo(12);
        assertThat(bloquants(corrige)).isEmpty();
        assertThat(corrige.getPlanReconstitue()).hasSize(13);
        assertThat(somme(corrige.getPlanReconstitue(), ReconstitutionPlanDto.Ligne::getSalPrincipal))
                .isEqualByComparingTo("29500000");
        // 15,5 M de capital rembourses couvrent 4 echeances de 3,75 M et 500 000 de la cinquieme
        assertThat(corrige.getPlanReconstitue().get(5).getSalPrincipal()).isEqualByComparingTo("3250000");
        // Les echeances 3 et 4 gardent leurs interets : le capital paye d'avance ne les solde pas
        assertThat(corrige.getPlanReconstitue().get(3).getIndEstado()).isEqualTo("A");
        assertThat(corrige.getPlanReconstitue().get(3).getSalPrincipal()).isEqualByComparingTo("0");
        assertThat(corrige.getPlanReconstitue().get(3).getSalInt()).isEqualByComparingTo("1125000");
        assertThat(corrige.getPlanReconstitue().get(3).getFecCancelacion()).isNull();
    }

    @Test
    @DisplayName("aucun produit n'est impose, comme dans la V3.7 : un autre produit rend le meme plan que le type 7")
    void toutProduit() {
        PlanCreditSafDto c = creditJeune();
        c.setTipCredito("3");
        ReconstitutionPlanDto autre = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);
        ReconstitutionPlanDto type7 = ReconstitutionPlanCalculateur.reconstituer(creditJeune(), AUJOURDHUI);
        assertThat(bloquants(autre)).isEmpty();
        assertThat(autre.isCalculable()).isTrue();
        assertThat(autre.getLignesCompletes()).isEqualTo(type7.getLignesCompletes());
    }

    @Test
    @DisplayName("un capital des mouvements qui ne concorde pas avec le solde bloque tout calcul")
    void mouvementsDiscordants() {
        PlanCreditSafDto c = creditJeune();
        mouvement(c, 1, LocalDate.of(2026, 12, 20), "500000", "0");

        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);

        assertThat(bloquants(r)).contains("Remboursements nets");
        assertThat(r.isCalculable()).isFalse();
        assertThat(r.getPlanReconstitue()).isEmpty();
        assertThat(r.getPlanActuel()).hasSize(2);
    }

    @Test
    @DisplayName("une echeance que l'imputation solde sans date de paiement connue est bloquante")
    void echeanceSoldeeSansDate() {
        PlanCreditSafDto c = credit("1", "2", "ME", "12000000", "11000000", "0", 12,
                LocalDate.of(2026, 1, 16), LocalDate.of(2027, 1, 16));
        ligne(c, 1, LocalDate.of(2026, 2, 16), "1000000", "0", "11000000", null, null);
        mouvement(c, 1, LocalDate.of(2026, 2, 16), "1000000", "0");

        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);

        assertThat(bloquants(r)).containsExactly("Dates de clôture");
        assertThat(r.getPlanReconstitue().get(1).getIndEstado()).isEqualTo("C");
        assertThat(r.getPlanReconstitue().get(0).getAction()).isEqualTo("LIGNE_0_CREEE");
    }

    @Test
    @DisplayName("les dates partent de l'ouverture : un credit du 31 ne glisse pas au 28")
    void datesDepuisLOuverture() {
        PlanCreditSafDto c = credit("7", "2", "ME", "3000000", "3000000", "24", 3,
                LocalDate.of(2027, 1, 31), LocalDate.of(2027, 4, 30));

        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(c, LocalDate.of(2027, 2, 1));

        assertThat(bloquants(r)).isEmpty();
        assertThat(r.getPlanReconstitue()).extracting(ReconstitutionPlanDto.Ligne::getFecCuota)
                .containsExactly(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 31),
                        LocalDate.of(2027, 4, 30));
        // Lineaire : 3 M x 24 % x 30 / 360 a chaque echeance
        assertThat(r.getPlanReconstitue().get(3).getMonInt()).isEqualByComparingTo("60000.00");
        assertThat(r.getControles()).anyMatch(x -> "Aucune ligne modèle".equals(x.getControle()));
    }

    @Test
    @DisplayName("echeance constante en jours reels : l'annuite de SAF au centime (558/551746)")
    void echeanceConstanteJoursReels() {
        PlanCreditSafDto c = credit("2", "1", "ME", "15000000", "15000000", "18", 12,
                LocalDate.of(2026, 12, 11), LocalDate.of(2027, 12, 11));

        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);

        assertThat(bloquants(r)).isEmpty();
        ReconstitutionPlanDto.Ligne une = r.getPlanReconstitue().get(1);
        assertThat(une.getMonCuota()).isEqualByComparingTo("1375059.58");
        assertThat(une.getMonPrincipal()).isEqualByComparingTo("1145744.51");
        assertThat(une.getMonInt()).isEqualByComparingTo("229315.07");
        assertThat(r.getPlanReconstitue().get(2).getMonPrincipal()).isEqualByComparingTo("1163260.28");
    }

    @Test
    @DisplayName("un credit clos, un type d'echeance ou une periodicite non traites sont refuses")
    void casNonTraites() {
        PlanCreditSafDto clos = creditJeune();
        clos.setIndEstado("C");
        assertThat(bloquants(ReconstitutionPlanCalculateur.reconstituer(clos, AUJOURDHUI)))
                .contains("État du crédit");

        PlanCreditSafDto type3 = creditJeune();
        type3.setTipCuota("3");
        assertThat(bloquants(ReconstitutionPlanCalculateur.reconstituer(type3, AUJOURDHUI)))
                .contains("Type d'échéance");

        PlanCreditSafDto enJours = creditJeune();
        enJours.setPerCuota("QU");
        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(enJours, AUJOURDHUI);
        assertThat(bloquants(r)).contains("Périodicité");
        assertThat(r.isCalculable()).isFalse();
    }

    @Test
    @DisplayName("un code numerique rendu « 2.00 » par SAF se lit comme « 2 »")
    void codesNumeriques() {
        PlanCreditSafDto c = creditJeune();
        c.setTipCalendario("2.00");
        c.setTipCuota(" 1 ");
        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(c, AUJOURDHUI);
        assertThat(bloquants(r)).isEmpty();
        assertThat(r.getCredit().getTipCalendario()).isEqualTo("2");
    }

    @Test
    @DisplayName("le classeur de l'apercu se produit, avec ses quatre feuilles")
    void classeur() throws Exception {
        ReconstitutionPlanDto r = ReconstitutionPlanCalculateur.reconstituer(creditJeune(), AUJOURDHUI);
        byte[] contenu = ReconstitutionPlanExcelUtils.classeur(r);
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(contenu))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(4);
            assertThat(wb.getSheet("PR_PLAN_PAGOS").getLastRowNum()).isEqualTo(13);
            assertThat(wb.getSheet("PR_PLAN_PAGOS").getRow(0).getLastCellNum()).isEqualTo((short) 36);
        }
    }
}
