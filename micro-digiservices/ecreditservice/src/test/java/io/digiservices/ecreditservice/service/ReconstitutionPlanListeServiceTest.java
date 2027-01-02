package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository.Cle;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository.Controle;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository.Ligne;
import io.digiservices.ecreditservice.service.ReconstitutionPlanListeService.LigneListe;
import io.digiservices.ecreditservice.utils.ReconstitutionPlanCalculateur;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La liste de travail de la reconstitution : l'etat affiche pour chaque credit, ce que le controle
 * conclut, et la prudence du passage (cloture de SAF, SAF muet). Le circuit sur de vraies bases se
 * verifie en local (voir la fiche du chantier).
 */
class ReconstitutionPlanListeServiceTest {

    private static final String UNE = "uuid-une";
    private static final String AUTRE = "uuid-autre";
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

    private ReconstitutionPlanService lecture;
    private ReconstitutionPlanSuiviRepository repository;
    private AlerteJournalRepository journal;
    private DonneesSafService donneesSaf;
    private ReconstitutionPlanListeService service;

    @BeforeEach
    void preparer() {
        lecture = mock(ReconstitutionPlanService.class);
        repository = mock(ReconstitutionPlanSuiviRepository.class);
        journal = mock(AlerteJournalRepository.class);
        donneesSaf = mock(DonneesSafService.class);
        HabilitationService habilitations = mock(HabilitationService.class);
        UserClient users = mock(UserClient.class);
        when(users.getUserByUuid(UNE)).thenReturn(User.builder().userId(1L).firstName("Personne").lastName("Une").build());
        when(users.getUserByUuid(AUTRE)).thenReturn(User.builder().userId(9L).firstName("Hors").lastName("Equipe").build());
        when(habilitations.estOperationnelDsig(UNE)).thenReturn(true);
        service = new ReconstitutionPlanListeService(lecture, repository, journal, donneesSaf, habilitations, users);
        ReflectionTestUtils.setField(service, "controleActif", true);
        ReflectionTestUtils.setField(service, "validiteJours", 7);
        ReflectionTestUtils.setField(service, "maxParPassage", 600);
        ReflectionTestUtils.setField(service, "pauseMs", 0L);
    }

    /** Un credit du produit donne, 12 M sur 12 mois, accorde il y a dix jours, sans ligne au plan. */
    private static PlanCreditSafDto credit(String produit) {
        Map<String, String> types = new LinkedHashMap<>();
        for (String c : COLONNES) {
            types.put(c, DATES.contains(c) ? "D" : TEXTES.contains(c) ? "T" : "N");
        }
        LocalDate ouverture = LocalDate.now().minusDays(10);
        return PlanCreditSafDto.builder().nbCredits(1).codEmpresa("00000").codAgencia("612").numCredito(900020L)
                .tipCredito(produit).indEstado("D").monCredito(new BigDecimal("12000000"))
                .monSaldo(new BigDecimal("12000000")).tasaInteres(new BigDecimal("36")).cantCuotas(12).perCuota("ME")
                .tipCuota("1").tipCalendario("2").plazoCredito(360).fecApertura(ouverture)
                .fecVencimiento(ouverture.plusMonths(12)).colonnes(COLONNES).typesColonnes(types)
                .lignes(new ArrayList<>()).mouvements(new ArrayList<>()).nbDeclencheurs(0).nbColonnesAuto(0).build();
    }

    private static Ligne ligne(String verdict, String bloquant, OffsetDateTime controleAt, OffsetDateTime ecarteAt,
                               String demandeStatut, OffsetDateTime demandeAt, Integer produit) {
        return new Ligne(1L, "612", "AGENCE D'ESSAI", 900020L, "C1", "MEMBRE", produit, "PLAN_EPUISE", null, new BigDecimal("1000"), 1, 12,
                null, OffsetDateTime.now(), verdict, null, null, bloquant, null, null, null, null, controleAt, ecarteAt,
                null, null, demandeStatut == null ? null : 5L, demandeStatut, demandeAt);
    }

    @Test
    @DisplayName("l'etat d'une ligne : la decision de l'equipe, puis la demande en cours, puis le verdict du controle")
    void etat() {
        OffsetDateTime hier = OffsetDateTime.now().minusDays(1);
        OffsetDateTime maintenant = OffsetDateTime.now();
        assertThat(ReconstitutionPlanListeService.etat(ligne(null, null, null, null, null, null, 7))).isEqualTo("NON_CONTROLE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, null, null, 7))).isEqualTo("RECONSTITUABLE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("BLOQUE", "Échéance unique", hier, null, null, null, 3))).isEqualTo("BLOQUE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, "DEMANDEE", maintenant, 7))).isEqualTo("EN_DEMANDE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, "EN_COURS", maintenant, 7))).isEqualTo("EN_DEMANDE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, "A_VERIFIER", maintenant, 7))).isEqualTo("A_VERIFIER");
        // une demande refusee, perimee ou en echec rend la ligne a son verdict
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, "REFUSEE", maintenant, 7))).isEqualTo("RECONSTITUABLE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, "ECHEC", maintenant, 7))).isEqualTo("RECONSTITUABLE");
        // reconstitue : affiche tant qu'un controle plus recent n'a pas relu le credit
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, null, "RECONSTITUE", maintenant, 7))).isEqualTo("RECONSTITUE");
        assertThat(ReconstitutionPlanListeService.etat(ligne("RIEN_A_ECRIRE", null, maintenant, null, "RECONSTITUE", hier, 7))).isEqualTo("RIEN_A_ECRIRE");
        // ecarte l'emporte sur tout
        assertThat(ReconstitutionPlanListeService.etat(ligne("RECONSTITUABLE", null, hier, maintenant, "DEMANDEE", maintenant, 7))).isEqualTo("ECARTE");
    }

    @Test
    @DisplayName("les compteurs : par etat, par controle bloquant (le plus frequent d'abord), par produit")
    void compteurs() {
        OffsetDateTime hier = OffsetDateTime.now().minusDays(1);
        List<LigneListe> lignes = new ArrayList<>();
        for (Ligne l : List.of(ligne("RECONSTITUABLE", null, hier, null, null, null, 7),
                ligne("RECONSTITUABLE", null, hier, null, null, null, 7),
                ligne("BLOQUE", "Échéance unique", hier, null, null, null, 3),
                ligne("BLOQUE", "Échéance unique", hier, null, null, null, 3),
                ligne("BLOQUE", "Remboursements nets", hier, null, null, null, 7),
                ligne(null, null, null, null, null, null, null))) {
            lignes.add(new LigneListe(l, ReconstitutionPlanListeService.etat(l)));
        }
        assertThat(ReconstitutionPlanListeService.parEtat(lignes)).extracting("cle", "nombre")
                .contains(org.assertj.core.groups.Tuple.tuple("RECONSTITUABLE", 2L),
                        org.assertj.core.groups.Tuple.tuple("BLOQUE", 3L),
                        org.assertj.core.groups.Tuple.tuple("NON_CONTROLE", 1L),
                        org.assertj.core.groups.Tuple.tuple("ECARTE", 0L));
        assertThat(ReconstitutionPlanListeService.bloquants(lignes)).extracting("cle", "nombre")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Échéance unique", 2L),
                        org.assertj.core.groups.Tuple.tuple("Remboursements nets", 1L));
        assertThat(ReconstitutionPlanListeService.parProduit(lignes)).extracting("produit", "total", "reconstituables", "bloques")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("7", 3L, 2L, 1L),
                        org.assertj.core.groups.Tuple.tuple("3", 2L, 0L, 2L),
                        org.assertj.core.groups.Tuple.tuple("?", 1L, 0L, 0L));
    }

    @Test
    @DisplayName("ce que le controle conclut : reconstituable, rien a ecrire, ou bloque avec le premier controle bloquant")
    void conclusion() {
        Controle ok = ReconstitutionPlanListeService.conclure(ReconstitutionPlanCalculateur.reconstituer(credit("7"), LocalDate.now()));
        assertThat(ok.verdict()).isEqualTo("RECONSTITUABLE");
        assertThat(ok.lignesAjoutees()).isEqualTo(13);
        assertThat(ok.bloquant()).isNull();
        assertThat(ok.codAgencia()).isEqualTo("612");

        // aucun produit n'est impose (script V3.7)
        Controle autreProduit = ReconstitutionPlanListeService.conclure(ReconstitutionPlanCalculateur.reconstituer(credit("3"), LocalDate.now()));
        assertThat(autreProduit.verdict()).isEqualTo("RECONSTITUABLE");
        assertThat(autreProduit.tipCredito()).isEqualTo("3");

        // un solde que les mouvements n'expliquent pas bloque
        PlanCreditSafDto incoherent = credit("7");
        incoherent.setMonSaldo(new BigDecimal("11000000"));
        Controle bloque = ReconstitutionPlanListeService.conclure(ReconstitutionPlanCalculateur.reconstituer(incoherent, LocalDate.now()));
        assertThat(bloque.verdict()).isEqualTo("BLOQUE");
        assertThat(bloque.bloquant()).isEqualTo("Remboursements nets");

        PlanCreditSafDto complet = credit("7");
        complet.setLignes(ReconstitutionPlanCalculateur.reconstituer(credit("7"), LocalDate.now()).getLignesCompletes());
        assertThat(ReconstitutionPlanListeService.conclure(ReconstitutionPlanCalculateur.reconstituer(complet, LocalDate.now())).verdict())
                .isEqualTo("RIEN_A_ECRIRE");
    }

    @Test
    @DisplayName("le passage garde un controle par credit, avec le solde releve par l'anomalie")
    void passage() {
        when(repository.aControler(any(), anyInt())).thenReturn(List.of(new Cle("612", 900020L, new BigDecimal("11999999")),
                new Cle("612", 1L, new BigDecimal("5000"))));
        when(lecture.lireSansPersonne("612", 900020L)).thenReturn(credit("7"));
        when(lecture.lireSansPersonne("612", 1L)).thenThrow(new ApiException("Le crédit 612/1 est introuvable dans SAF"));

        service.passer(true, "essai");

        ArgumentCaptor<Controle> garde = ArgumentCaptor.forClass(Controle.class);
        ArgumentCaptor<BigDecimal> solde = ArgumentCaptor.forClass(BigDecimal.class);
        verify(repository, times(2)).enregistrer(garde.capture(), solde.capture());
        assertThat(garde.getAllValues()).extracting(Controle::verdict).containsExactly("RECONSTITUABLE", "BLOQUE");
        assertThat(garde.getAllValues().get(1).bloquant()).isEqualTo("Lecture du crédit");
        assertThat(solde.getAllValues().get(0)).isEqualByComparingTo("11999999");
        verify(journal).execution(eq(ReconstitutionPlanListeService.JOB), eq("SUCCES"), eq(1), any(), eq(2), any(), any(),
                any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("SAF en cloture : le passage ne lit rien")
    void cloture() {
        when(donneesSaf.productionFermee()).thenReturn(true);
        service.passer(true, "essai");
        verify(repository, never()).aControler(any(), anyInt());
        verify(lecture, never()).lireSansPersonne(anyString(), anyLong());
        verify(journal).execution(eq(ReconstitutionPlanListeService.JOB), eq("IGNORE"), eq(1), any(), any(), any(), any(),
                any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("SAF muet : rien n'est garde, et le passage s'arrete apres cinq lectures sans reponse")
    void safMuet() {
        List<Cle> cles = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            cles.add(new Cle("612", i, BigDecimal.TEN));
        }
        when(repository.aControler(any(), anyInt())).thenReturn(cles);
        when(lecture.lireSansPersonne(anyString(), anyLong())).thenThrow(new ApiException(ReconstitutionPlanService.SAF_MUET));

        service.passer(true, "essai");

        verify(lecture, times(ReconstitutionPlanListeService.ECHECS_DE_SUITE_MAX)).lireSansPersonne(anyString(), anyLong());
        verify(repository, never()).enregistrer(any(), any());
        verify(journal).execution(eq(ReconstitutionPlanListeService.JOB), eq("ECHEC"), eq(1), any(), eq(0), any(), any(),
                any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("le passage quotidien ne rejoue que les controles de plus de sept jours ; a la demande, toute la liste")
    void perimetreDuPassage() {
        when(repository.aControler(any(), anyInt())).thenReturn(List.of());
        ArgumentCaptor<OffsetDateTime> avant = ArgumentCaptor.forClass(OffsetDateTime.class);

        service.passer(false, "planificateur");
        service.passer(true, "essai");

        verify(repository, times(2)).aControler(avant.capture(), eq(600));
        assertThat(avant.getAllValues().get(0)).isBefore(OffsetDateTime.now().minusDays(6));
        assertThat(avant.getAllValues().get(1)).isAfter(OffsetDateTime.now().minusMinutes(1));
    }

    @Test
    @DisplayName("reserve a l'equipe operationnelle ; un ecart demande un motif et un credit de la liste")
    void ecart() {
        assertThatThrownBy(() -> service.liste(AUTRE)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.lancer(AUTRE)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.ecarter(AUTRE, "612", 900020L, "Traite a part")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.remettre(AUTRE, "612", 900020L)).isInstanceOf(ApiException.class);

        assertThatThrownBy(() -> service.ecarter(UNE, "612", 900020L, "court")).hasMessageContaining("motif");
        assertThatThrownBy(() -> service.ecarter(UNE, "612", 900020L, "Credit en contentieux")).hasMessageContaining("pas dans la liste");
        verify(repository, never()).ecarter(anyString(), anyLong(), anyLong(), anyString(), anyString());

        when(repository.dansLaListe("612", 900020L)).thenReturn(true);
        service.ecarter(UNE, " 612 ", 900020L, "Credit en contentieux");
        verify(repository).ecarter("612", 900020L, 1L, "Personne Une", "Credit en contentieux");

        assertThatThrownBy(() -> service.remettre(UNE, "612", 900020L)).hasMessageContaining("pas écarté");
        when(repository.remettre("612", 900020L)).thenReturn(true);
        service.remettre(UNE, "612", 900020L);
    }
}
