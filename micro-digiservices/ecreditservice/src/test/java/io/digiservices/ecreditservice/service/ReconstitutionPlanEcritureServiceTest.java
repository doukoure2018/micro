package io.digiservices.ecreditservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.PlanCreditEcritureDto;
import io.digiservices.clients.portefeuille.PlanCreditEcritureResultat;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository.Complete;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository.Demande;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository.Ligne;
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
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'ecriture du plan dans SAF : l'interrupteur, les deux personnes, la demande perimee, le plafond
 * du jour, et la relecture qui fait foi. SAF et ebanking sont simules ; le circuit entier se
 * verifie sur des bases locales (voir la fiche du chantier).
 */
class ReconstitutionPlanEcritureServiceTest {

    private static final String UNE = "uuid-une";
    private static final String DEUX = "uuid-deux";
    private static final String AUTRE = "uuid-autre";
    private static final String MOTIF = "Plan incomplet signale par l'agence";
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

    private final ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
    private ReconstitutionPlanService lecture;
    private ReconstitutionPlanRepository repository;
    private EbankingPortefeuilleClient client;
    private SlackNotifier slack;
    private ReconstitutionPlanEcritureService service;

    @BeforeEach
    void preparer() {
        lecture = mock(ReconstitutionPlanService.class);
        repository = mock(ReconstitutionPlanRepository.class);
        client = mock(EbankingPortefeuilleClient.class);
        slack = mock(SlackNotifier.class);
        UserClient users = mock(UserClient.class);
        HabilitationService habilitations = mock(HabilitationService.class);
        when(users.getUserByUuid(UNE)).thenReturn(User.builder().userId(1L).firstName("Personne").lastName("Une").build());
        when(users.getUserByUuid(DEUX)).thenReturn(User.builder().userId(2L).firstName("Personne").lastName("Deux").build());
        when(users.getUserByUuid(AUTRE)).thenReturn(User.builder().userId(9L).firstName("Hors").lastName("Equipe").build());
        when(habilitations.estOperationnelDsig(UNE)).thenReturn(true);
        when(habilitations.estOperationnelDsig(DEUX)).thenReturn(true);
        service = new ReconstitutionPlanEcritureService(lecture, repository, client, users, slack, om, habilitations);
        ReflectionTestUtils.setField(service, "cle", "la-cle");
        ReflectionTestUtils.setField(service, "plafondJour", 5);
    }

    /** Un credit de 12 M sur 12 mois, accorde il y a dix jours, sans aucune ligne au plan. */
    private static PlanCreditSafDto credit() {
        Map<String, String> types = new LinkedHashMap<>();
        for (String c : COLONNES) {
            types.put(c, DATES.contains(c) ? "D" : TEXTES.contains(c) ? "T" : "N");
        }
        LocalDate ouverture = LocalDate.now().minusDays(10);
        return PlanCreditSafDto.builder().nbCredits(1).codEmpresa("00000").codAgencia("612").numCredito(900020L)
                .codCliente("C1").nomCliente("MEMBRE D'ESSAI").tipCredito("7").indEstado("D")
                .monCredito(new BigDecimal("12000000")).monSaldo(new BigDecimal("12000000"))
                .tasaInteres(new BigDecimal("36")).cantCuotas(12).perCuota("ME").tipCuota("1").tipCalendario("2")
                .plazoCredito(360).fecApertura(ouverture).fecVencimiento(ouverture.plusMonths(12))
                .colonnes(COLONNES).typesColonnes(types).lignes(new ArrayList<>()).mouvements(new ArrayList<>())
                .nbDeclencheurs(0).nbColonnesAuto(0).build();
    }

    private static ReconstitutionPlanDto apercu(PlanCreditSafDto saf) {
        return ReconstitutionPlanCalculateur.reconstituer(saf, LocalDate.now());
    }

    /** Le meme credit une fois son plan ecrit. */
    private static PlanCreditSafDto creditEcrit() {
        PlanCreditSafDto saf = credit();
        saf.setLignes(apercu(credit()).getLignesCompletes());
        return saf;
    }

    /** La demande telle que digi la garde, posee par la personne n° 1. */
    private Complete demande(String statut) throws Exception {
        PlanCreditSafDto saf = credit();
        ReconstitutionPlanDto a = apercu(saf);
        Ligne l = new Ligne(7L, "612", 900020L, "C1", "MEMBRE D'ESSAI", "7", statut, saf.getMonCredito(), saf.getMonSaldo(),
                12, 0, a.getLignesCompletes().size(), a.getLignesAjoutees(), a.getLignesModifiees(), a.getNbAttentions(),
                MOTIF, 1L, "Personne Une", OffsetDateTime.now(), null, null, null, null, null, null, null, null, null, null);
        return new Complete(l, "00000", "D", 0, BigDecimal.ZERO, BigDecimal.ZERO, om.writeValueAsString(COLONNES),
                om.writeValueAsString(saf.getTypesColonnes()), om.writeValueAsString(saf.getLignes()),
                om.writeValueAsString(a.getLignesCompletes()), "[]");
    }

    private void enBase(Complete c) {
        when(repository.complete(7L)).thenReturn(Optional.of(c));
        when(repository.parId(7L)).thenReturn(Optional.of(c.ligne()));
    }

    @Test
    @DisplayName("le jeu d'essai est un credit reconstituable : aucun controle bloquant, treize lignes a ecrire")
    void jeuDEssai() {
        ReconstitutionPlanDto a = apercu(credit());
        assertThat(a.getNbBloquants()).as(String.valueOf(a.getControles())).isZero();
        assertThat(a.getLignesCompletes()).hasSize(13);
        assertThat(ReconstitutionPlanEcritureService.refusDeLApercu(a)).isNull();
        assertThat(ReconstitutionPlanEcritureService.refusDeLApercu(apercu(creditEcrit()))).contains("rien à écrire");
    }

    @Test
    @DisplayName("sans cle : tout est eteint, ni SAF ni la base ne sont touches")
    void eteintSansCle() throws Exception {
        ReflectionTestUtils.setField(service, "cle", " ");
        enBase(demande("DEMANDEE"));
        assertThat(service.droits(UNE)).containsEntry("peutVoir", true).containsEntry("ecriture", false);
        assertThatThrownBy(() -> service.demander(UNE, "612", 900020L, MOTIF)).hasMessageContaining("pas activée");
        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("pas activée");
        assertThatThrownBy(() -> service.annuler(DEUX, 7L, MOTIF, 900020L)).hasMessageContaining("pas activée");
        verify(lecture, never()).lire(anyString(), anyString(), anyLong());
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
        verify(repository, never()).demander(any());
    }

    @Test
    @DisplayName("hors de l'equipe operationnelle : ni demande, ni validation, ni journal")
    void reserveALEquipe() throws Exception {
        enBase(demande("DEMANDEE"));
        assertThat(service.droits(AUTRE)).containsEntry("peutVoir", false).containsEntry("ecriture", false);
        assertThatThrownBy(() -> service.demander(AUTRE, "612", 900020L, MOTIF)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.valider(AUTRE, 7L, 900020L)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.refuser(AUTRE, 7L, MOTIF)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.annuler(AUTRE, 7L, MOTIF, 900020L)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.journal(AUTRE)).isInstanceOf(ApiException.class);
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("la demande garde le plan d'avant et le plan a ecrire, et n'ecrit rien dans SAF")
    void demande() throws Exception {
        when(lecture.lire(UNE, "612", 900020L)).thenReturn(credit());
        when(repository.demander(any())).thenReturn(7L);
        when(repository.parId(7L)).thenReturn(Optional.of(demande("DEMANDEE").ligne()));

        assertThatThrownBy(() -> service.demander(UNE, "612", 900020L, "court")).hasMessageContaining("motif");
        assertThat(service.demander(UNE, "612", 900020L, MOTIF).statut()).isEqualTo("DEMANDEE");

        ArgumentCaptor<Demande> posee = ArgumentCaptor.forClass(Demande.class);
        verify(repository).demander(posee.capture());
        assertThat(posee.getValue().lignesAvant()).isZero();
        assertThat(posee.getValue().lignesApres()).isEqualTo(13);
        assertThat(posee.getValue().lignesAjoutees()).isEqualTo(13);
        assertThat(posee.getValue().parUserId()).isEqualTo(1L);
        assertThat(posee.getValue().planApresJson()).contains("NUM_CUOTA");
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("un credit deja en demande, ou dont le plan est complet, ne se redemande pas")
    void demandeRefusee() {
        when(lecture.lire(UNE, "612", 900020L)).thenReturn(credit());
        when(repository.vivante("612", 900020L)).thenReturn(true);
        assertThatThrownBy(() -> service.demander(UNE, "612", 900020L, MOTIF)).hasMessageContaining("déjà une reconstitution");

        when(lecture.lire(UNE, "612", 900021L)).thenReturn(creditEcrit());
        assertThatThrownBy(() -> service.demander(UNE, "612", 900021L, MOTIF)).hasMessageContaining("rien à écrire");
        verify(repository, never()).demander(any());
    }

    @Test
    @DisplayName("deux personnes : celle qui demande ne valide pas, et le numero se retape")
    void deuxPersonnes() throws Exception {
        enBase(demande("DEMANDEE"));
        assertThatThrownBy(() -> service.valider(UNE, 7L, 900020L)).hasMessageContaining("seconde personne");
        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900021L)).hasMessageContaining("ne correspond pas");
        assertThatThrownBy(() -> service.valider(DEUX, 7L, null)).hasMessageContaining("ne correspond pas");
        verify(repository, never()).prendre(anyLong(), anyLong(), anyString());
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("plafond du jour atteint : la validation attend demain, la demande reste en attente")
    void plafond() throws Exception {
        enBase(demande("DEMANDEE"));
        when(repository.ecrituresDuJour()).thenReturn(5);
        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("plafond de 5");
        verify(repository, never()).prendre(anyLong(), anyLong(), anyString());
        verify(repository, never()).ecarter(anyLong(), anyString(), anyLong(), anyString(), anyString());
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("le credit a change depuis la demande : perimee, ebanking n'est pas appele")
    void perimee() throws Exception {
        enBase(demande("DEMANDEE"));
        PlanCreditSafDto change = credit();
        change.setMonSaldo(new BigDecimal("11000000"));
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(change);

        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("périmée").hasMessageContaining("solde");
        verify(repository).ecarter(eq(7L), eq("PERIMEE"), eq(2L), eq("Personne Deux"), anyString());
        verify(repository, never()).prendre(anyLong(), anyLong(), anyString());
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("un remboursement enregistre depuis la demande la perime aussi")
    void perimeeParUnRemboursement() throws Exception {
        enBase(demande("DEMANDEE"));
        PlanCreditSafDto change = credit();
        change.getMouvements().add(new PlanCreditSafDto.Mouvement());
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(change);
        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("périmée");
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("validation : ebanking ecrit, SAF est relu, et c'est la relecture qui fait dire « reconstitue »")
    void validation() throws Exception {
        Complete c = demande("DEMANDEE");
        enBase(c);
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(credit(), creditEcrit());
        when(repository.prendre(7L, 2L, "Personne Deux")).thenReturn(true);
        when(client.ecrirePlanCredit(eq("612"), eq(900020L), any(), eq("la-cle")))
                .thenReturn(PlanCreditEcritureResultat.builder().ecrit(true).lignesAjoutees(13).build());
        when(slack.estConfigure()).thenReturn(true);

        service.valider(DEUX, 7L, 900020L);

        ArgumentCaptor<PlanCreditEcritureDto> envoye = ArgumentCaptor.forClass(PlanCreditEcritureDto.class);
        verify(client).ecrirePlanCredit(eq("612"), eq(900020L), envoye.capture(), eq("la-cle"));
        assertThat(envoye.getValue().isRetour()).isFalse();
        assertThat(envoye.getValue().getLignesAttendues()).isEmpty();
        assertThat(envoye.getValue().getLignesCibles()).hasSize(13);
        assertThat(envoye.getValue().getMonSaldo()).isEqualByComparingTo("12000000");
        verify(repository).terminer(eq(7L), eq("RECONSTITUE"), isNull());
        verify(slack).envoyer(anyString(), anyString());
    }

    @Test
    @DisplayName("ebanking refuse : ECHEC, et l'ecran lit que rien n'a ete ecrit")
    void refusDEbanking() throws Exception {
        enBase(demande("DEMANDEE"));
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(credit());
        when(repository.prendre(7L, 2L, "Personne Deux")).thenReturn(true);
        when(client.ecrirePlanCredit(any(), any(), any(), any()))
                .thenReturn(PlanCreditEcritureResultat.refuse("Un déclencheur est actif sur PR.PR_PLAN_PAGOS"));

        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L))
                .hasMessageContaining("déclencheur").hasMessageContaining("Rien n'a été écrit");
        verify(repository).terminer(eq(7L), eq("ECHEC"), anyString());
    }

    @Test
    @DisplayName("ebanking ne repond pas et le plan relu est celui d'avant : ECHEC, jamais « reconstitue »")
    void ebankingMuet() throws Exception {
        enBase(demande("DEMANDEE"));
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(credit());
        when(repository.prendre(7L, 2L, "Personne Deux")).thenReturn(true);
        when(client.ecrirePlanCredit(any(), any(), any(), any())).thenThrow(new IllegalStateException("delai depasse"));

        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("Rien n'a été écrit");
        verify(repository).terminer(eq(7L), eq("ECHEC"), anyString());
    }

    @Test
    @DisplayName("ebanking ne repond pas mais le plan relu est le plan voulu : la relecture fait foi, reconstitue")
    void relectureFaitFoi() throws Exception {
        enBase(demande("DEMANDEE"));
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(credit(), creditEcrit());
        when(repository.prendre(7L, 2L, "Personne Deux")).thenReturn(true);
        when(client.ecrirePlanCredit(any(), any(), any(), any())).thenThrow(new IllegalStateException("delai depasse"));

        service.valider(DEUX, 7L, 900020L);
        verify(repository).terminer(eq(7L), eq("RECONSTITUE"), isNull());
    }

    @Test
    @DisplayName("SAF illisible apres une ecriture annoncee faite : A_VERIFIER et alerte, jamais « reconstitue »")
    void aVerifier() throws Exception {
        enBase(demande("DEMANDEE"));
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(credit()).thenThrow(new ApiException("SAF n'a pas répondu"));
        when(repository.prendre(7L, 2L, "Personne Deux")).thenReturn(true);
        when(client.ecrirePlanCredit(any(), any(), any(), any()))
                .thenReturn(PlanCreditEcritureResultat.builder().ecrit(true).build());
        when(slack.estConfigure()).thenReturn(true);

        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("vérifiez le plan");
        verify(repository).terminer(eq(7L), eq("A_VERIFIER"), anyString());
        verify(slack).envoyer(anyString(), anyString());
    }

    @Test
    @DisplayName("une demande prise par une autre personne au meme instant n'ecrit pas deux fois")
    void doubleValidation() throws Exception {
        enBase(demande("DEMANDEE"));
        when(lecture.lire(DEUX, "612", 900020L)).thenReturn(credit());
        when(repository.prendre(7L, 2L, "Personne Deux")).thenReturn(false);
        assertThatThrownBy(() -> service.valider(DEUX, 7L, 900020L)).hasMessageContaining("autre personne");
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }

    @Test
    @DisplayName("retour a l'etat initial : le plan ecrit est attendu, le plan d'avant est demande, lignes retirees")
    void retour() throws Exception {
        enBase(demande("RECONSTITUE"));
        when(lecture.lire(UNE, "612", 900020L)).thenReturn(creditEcrit(), credit());
        when(client.ecrirePlanCredit(any(), any(), any(), any()))
                .thenReturn(PlanCreditEcritureResultat.builder().ecrit(true).lignesSupprimees(13).build());

        assertThatThrownBy(() -> service.annuler(UNE, 7L, MOTIF, 1L)).hasMessageContaining("ne correspond pas");
        service.annuler(UNE, 7L, MOTIF, 900020L);

        ArgumentCaptor<PlanCreditEcritureDto> envoye = ArgumentCaptor.forClass(PlanCreditEcritureDto.class);
        verify(client).ecrirePlanCredit(eq("612"), eq(900020L), envoye.capture(), eq("la-cle"));
        assertThat(envoye.getValue().isRetour()).isTrue();
        assertThat(envoye.getValue().getLignesAttendues()).hasSize(13);
        assertThat(envoye.getValue().getLignesCibles()).isEmpty();
        verify(repository).annuler(7L, 1L, "Personne Une", MOTIF);
    }

    @Test
    @DisplayName("retour refuse si le credit a bouge depuis la reconstitution, ou si elle n'a pas eu lieu")
    void retourRefuse() throws Exception {
        enBase(demande("RECONSTITUE"));
        PlanCreditSafDto paye = creditEcrit();
        paye.getLignes().get(1).put("SAL_INT", "0.00");
        when(lecture.lire(UNE, "612", 900020L)).thenReturn(paye);
        assertThatThrownBy(() -> service.annuler(UNE, 7L, MOTIF, 900020L)).hasMessageContaining("Retour impossible");
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());

        enBase(demande("ECHEC"));
        assertThatThrownBy(() -> service.annuler(UNE, 7L, MOTIF, 900020L)).hasMessageContaining("Seule une reconstitution effectuée");
        verify(repository, never()).annuler(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("refus d'une demande : un motif, et seulement tant qu'elle attend")
    void refus() throws Exception {
        enBase(demande("DEMANDEE"));
        assertThatThrownBy(() -> service.refuser(DEUX, 7L, "")).hasMessageContaining("motif");
        when(repository.ecarter(7L, "REFUSEE", 2L, "Personne Deux", MOTIF)).thenReturn(true);
        service.refuser(DEUX, 7L, MOTIF);
        verify(repository).ecarter(7L, "REFUSEE", 2L, "Personne Deux", MOTIF);

        when(repository.ecarter(7L, "REFUSEE", 1L, "Personne Une", MOTIF)).thenReturn(false);
        assertThatThrownBy(() -> service.refuser(UNE, 7L, MOTIF)).hasMessageContaining("plus en attente");
        verify(client, never()).ecrirePlanCredit(any(), any(), any(), any());
    }
}
