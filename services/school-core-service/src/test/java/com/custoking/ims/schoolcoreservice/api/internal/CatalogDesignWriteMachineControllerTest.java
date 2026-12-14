package com.custoking.ims.schoolcoreservice.api.internal;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderFormService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class CatalogDesignWriteMachineControllerTest {
    @Test void signedOwnerResolveUsesCatalogueOrdersPathAndReturnsDurableGeneration()throws Exception {
        var forms=mock(CatalogOrderFormService.class);var request=UUID.randomUUID();
        when(forms.resolveDesignWrite("CK-1",request)).thenReturn(new CatalogOrderFormService.DesignWriteResolution("COMMITTED",4));
        MockMvcBuilders.standaloneSetup(new CatalogDesignWriteMachineController(forms)).build()
            .perform(post("/api/v1/internal/catalog/orders/CK-1/design-writes/"+request+"/resolve"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("COMMITTED")).andExpect(jsonPath("$.generation").value(4));
        verify(forms).resolveDesignWrite("CK-1",request);
    }
}
