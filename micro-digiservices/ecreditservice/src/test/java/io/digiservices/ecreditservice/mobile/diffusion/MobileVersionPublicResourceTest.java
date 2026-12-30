package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Le téléchargement public de l'APK : le bon type de fichier pour qu'Android propose
 * l'installation, la reprise après coupure, et un compteur qui ne compte pas les reprises.
 */
class MobileVersionPublicResourceTest {

    @TempDir
    Path dossier;

    private MobileVersionService service;
    private MockMvc mvc;

    @BeforeEach
    void preparer() throws Exception {
        service = mock(MobileVersionService.class);
        mvc = MockMvcBuilders.standaloneSetup(new MobileVersionPublicResource(service)).build();
        Path apk = dossier.resolve("7.apk");
        Files.writeString(apk, "0123456789");
        when(service.fichier(7L)).thenReturn(apk);
    }

    private void enLigne() {
        when(service.enLigne()).thenReturn(Optional.of(new VersionVue(7L, "EN_LIGNE", "1.2.0", 12,
                "com.digiservices.digicrg", null, false, "app.apk", 10, "abc", 0, "x", null, "x", null, null, null, null, null, null)));
    }

    @Test
    void fichierServiCommeUnApk() throws Exception {
        enLigne();

        mvc.perform(get("/ecredit/public/application-mobile/apk"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.android.package-archive"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"digi-crg-1.2.0.apk\""))
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(content().string("0123456789"));

        verify(service).compterTelechargement(7L);
    }

    @Test
    void uneRepriseEstServieSansEtreComptee() throws Exception {
        enLigne();

        mvc.perform(get("/ecredit/public/application-mobile/apk").header("Range", "bytes=4-"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 4-9/10"))
                .andExpect(content().string("456789"));

        verify(service, never()).compterTelechargement(7L);
    }

    @Test
    void unTelechargementDecoupeDesLeDebutEstCompteUneFois() throws Exception {
        enLigne();

        mvc.perform(get("/ecredit/public/application-mobile/apk").header("Range", "bytes=0-3"))
                .andExpect(status().isPartialContent())
                .andExpect(content().string("0123"));

        verify(service, times(1)).compterTelechargement(7L);
    }

    @Test
    void sansVersionEnLigneRienNEstServi() throws Exception {
        when(service.enLigne()).thenReturn(Optional.empty());
        when(service.publique()).thenReturn(Optional.empty());

        mvc.perform(get("/ecredit/public/application-mobile/apk")).andExpect(status().isNotFound());
        mvc.perform(get("/ecredit/public/application-mobile").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.disponible").value(false));
    }
}
