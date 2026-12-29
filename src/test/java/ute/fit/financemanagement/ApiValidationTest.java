package ute.fit.financemanagement;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ute.fit.financemanagement.controller.TransactionController;
import ute.fit.financemanagement.controller.UserController;
import ute.fit.financemanagement.dto.request.FamilyRequests;
import ute.fit.financemanagement.dto.request.UserRequests;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.exception.GlobalExceptionHandler;
import ute.fit.financemanagement.repository.AccountRepository;
import ute.fit.financemanagement.repository.FamilyRepository;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.repository.NotificationRepository;
import ute.fit.financemanagement.repository.PersonRepository;
import ute.fit.financemanagement.repository.TransactionRepository;
import ute.fit.financemanagement.service.FamilyAccess;
import ute.fit.financemanagement.service.TransactionService;
import ute.fit.financemanagement.service.UserService;
import ute.fit.financemanagement.service.impl.FamilyServiceImpl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ApiValidationTest {
    private static final String TRANSACTIONS = "/api/v1/transactions";
    private final TransactionService transactions = mock(TransactionService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new TransactionController(transactions), new UserController(mock(UserService.class)))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void rejectsInvalidTransactionBodiesBeforeCallingService() throws Exception {
        for (String body : new String[]{
                "",
                """
                {"financialCategoryId":1,"content":"QA","amount":1e25,"transactionType":"EXPENSE"}
                """,
                """
                {"financialCategoryId":1,"content":"QA","amount":{"value":1},"transactionType":"EXPENSE"}
                """,
                """
                {"financialCategoryId":1,"content":"QA","amount":1,"transactionType":"UNKNOWN"}
                """}) {
            mvc.perform(post(TRANSACTIONS).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400));
        }
        mvc.perform(post(TRANSACTIONS).contentType(MediaType.TEXT_PLAIN).content("not-json"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(patch(TRANSACTIONS))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"));
        verifyNoInteractions(transactions);
    }

    @Test
    void limitsDescriptionWithoutCountingMobileContext() {
        String header = "Gia đình: Nhà (#FN-2)\nSự cố: Khác\nTiêu đề: QA\n\n";
        for (String prefix : new String[]{"", header}) {
            assertTrue(new UserRequests.CreateSupportTicket(prefix + "a".repeat(500)).isDescriptionValid());
            assertFalse(new UserRequests.CreateSupportTicket(prefix + "a".repeat(501)).isDescriptionValid());
            assertFalse(new UserRequests.CreateSupportTicket(prefix + "  ").isDescriptionValid());
        }
    }

    @Test
    void rejectsDuplicateCategoryBeforeSaving() {
        var families = mock(FamilyRepository.class);
        var categories = mock(FinancialCategoryRepository.class);
        var service = new FamilyServiceImpl(families, categories, mock(TransactionRepository.class),
                mock(PersonRepository.class), mock(AccountRepository.class), mock(NotificationRepository.class),
                new FamilyAccess(families));
        when(families.findForUpdate(7L)).thenReturn(java.util.Optional.of(Family.create("Nhà", 1L)));
        when(categories.existsByFamilyIdAndNameIgnoreCase(7L, "Ăn uống")).thenReturn(true);
        var request = new FamilyRequests.CreateCategory("  Ăn uống ", null, BigDecimal.TEN,
                BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN);
        var error = assertThrows(ApiException.class, () -> service.createCategory(7L, request, 1L));
        assertEquals(409, error.getStatus().value());
        verify(categories, never()).save(any());
    }
}
