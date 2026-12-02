package ru.ticket.legal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import ru.ticket.legal.LegalModels.*;

class LegalDisabledTest {
    @Test
    void draftModeRequiresNoStorageAndDoesNotExposeDocuments() {
        var store = mock(LegalStore.class);
        var legal = new LegalService(store, Mode.DRAFT, Clock.systemUTC());
        assertFalse(legal.requiredForNewAccounts());
        assertEquals("LEGAL_NOT_PUBLISHED", assertThrows(LegalException.class,
                () -> legal.document(Type.TERMS_OF_USE, "ru")).code());
        assertThrows(LegalException.class, () -> legal.accept("fixture", null, Channel.ACCOUNT));
        verifyNoInteractions(store);
    }
}
