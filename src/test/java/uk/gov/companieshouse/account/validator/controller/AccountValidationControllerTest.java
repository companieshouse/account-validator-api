package uk.gov.companieshouse.account.validator.controller;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static uk.gov.companieshouse.account.validator.model.validation.RequestStatus.STATE_PENDING;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import uk.gov.companieshouse.account.validator.exceptionhandler.MissingEnvironmentVariableException;
import uk.gov.companieshouse.account.validator.exceptionhandler.ResponseException;
import uk.gov.companieshouse.account.validator.exceptionhandler.XBRLValidationException;
import uk.gov.companieshouse.account.validator.model.File;
import uk.gov.companieshouse.account.validator.model.content.AccountsDetails;
import uk.gov.companieshouse.account.validator.model.felix.ixbrl.Results;
import uk.gov.companieshouse.account.validator.model.validation.RequestStatus;
import uk.gov.companieshouse.account.validator.model.validation.ValidationRequest;
import uk.gov.companieshouse.account.validator.repository.RequestStatusRepository;
import uk.gov.companieshouse.account.validator.security.AuthenticationHelper;
import uk.gov.companieshouse.account.validator.service.AccountValidationStrategy;
import uk.gov.companieshouse.account.validator.service.factory.request.status.RequestStatusFactory;
import uk.gov.companieshouse.account.validator.service.file.transfer.FileTransferStrategy;
import uk.gov.companieshouse.account.validator.service.maintenance.AccountMaintenanceService;
import uk.gov.companieshouse.api.model.felixvalidator.PackageTypeApi;
import uk.gov.companieshouse.api.model.felixvalidator.ValidationStatusApi;
import uk.gov.companieshouse.api.filetransfer.FileDetailsApi;
import uk.gov.companieshouse.environment.EnvironmentReader;
import uk.gov.companieshouse.logging.Logger;

import java.util.Optional;

@ExtendWith(MockitoExtension.class)
class AccountValidationControllerTest {

    AccountsDetails accountsDetails;

    AccountsDetails accountsDetailsWithoutPackage;

    @Mock
    AccountValidationStrategy accountValidationStrategy;

    @Mock
    FileTransferStrategy fileTransferStrategy;

    @Mock
    Logger logger;

    @Mock
    RequestStatusRepository repository;

    @Mock
    RestTemplate restTemplate;

    @Mock
    RequestStatus requestStatus;

    @Mock
    ValidationRequest validationRequest;

    @Mock
    EnvironmentReader environmentReader;

    @Mock
    File file;

    @Mock
    RequestStatusFactory requestStatusFactory;

    AccountValidationController controller;

    @Mock
    AccountMaintenanceService accountMaintenanceService;

    @Mock
    AuthenticationHelper authenticationHelper;

    @Mock
    HttpServletRequest httpRequest;

    @Captor
    ArgumentCaptor<RequestStatus> requestStatusCaptor;

    @Captor
    ArgumentCaptor<FileDetailsApi> detailsApiArgumentCaptor;

    private static final String COMPANY_NUMBER = "00006400";

    @BeforeEach
    void setUp() {
        controller = new AccountValidationController(
                accountValidationStrategy,
                fileTransferStrategy,
                logger,
                repository,
                restTemplate,
                environmentReader,
                accountMaintenanceService,
                requestStatusFactory,
                authenticationHelper);
        accountsDetails = new AccountsDetails(PackageTypeApi.UKSEF, COMPANY_NUMBER);
        accountsDetailsWithoutPackage = new AccountsDetails();
    }

    @Test
    @DisplayName("Submit file for validation")
    void submitForValidation() throws XBRLValidationException {
        // Given
        String fileId = "fileId";
        setupFile(fileId, file);

        // When
        when(validationRequest.getPackageType()).thenReturn(PackageTypeApi.UKSEF);
        when(validationRequest.getCompanyNumber()).thenReturn(COMPANY_NUMBER);
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");
        when(requestStatusFactory.pending(fileId, null, ValidationStatusApi.UPLOADED_TO_FTS, "owner-1"))
                .thenReturn(requestStatus);
        when(requestStatus.status()).thenReturn(STATE_PENDING);
        var resp = controller.submitForValidation(validationRequest, httpRequest);

        // Then

        // pending status was returned
        assertThat(resp.getBody(), instanceOf(RequestStatus.class));
        RequestStatus body = (RequestStatus) resp.getBody();
        assertNotNull(body);
        assertEquals(STATE_PENDING, body.status());

        // Pending status was saved to the database
        verify(repository).save(requestStatusCaptor.capture());
        RequestStatus requestStatus = requestStatusCaptor.getValue();
        assertEquals(STATE_PENDING, requestStatus.status());

        // Validation was started
        verify(accountValidationStrategy).startValidation(detailsApiArgumentCaptor.capture(), eq(accountsDetails));
        assertEquals(fileId, detailsApiArgumentCaptor.getValue().getId());

    }

    @Test
    @DisplayName("Submit file for validation without package type")
    void submitForValidationWithoutPackageType() throws XBRLValidationException {
        // Given
        String fileId = "fileId";
        setupFile(fileId, file);

        // When
        when(validationRequest.getPackageType()).thenReturn(null);
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");
        when(requestStatusFactory.pending(fileId, null, ValidationStatusApi.UPLOADED_TO_FTS, "owner-1"))
                .thenReturn(requestStatus);
        when(requestStatus.status()).thenReturn(STATE_PENDING);
        var resp = controller.submitForValidation(validationRequest, httpRequest);

        // Then

        // pending status was returned
        assertThat(resp.getBody(), instanceOf(RequestStatus.class));
        RequestStatus body = (RequestStatus) resp.getBody();
        assertNotNull(body);
        assertEquals(STATE_PENDING, body.status());

        // Pending status was saved to the database
        verify(repository).save(requestStatusCaptor.capture());
        RequestStatus requestStatus = requestStatusCaptor.getValue();
        assertEquals(STATE_PENDING, requestStatus.status());

        // Validation was started
        verify(accountValidationStrategy).startValidation(detailsApiArgumentCaptor.capture(), eq(accountsDetailsWithoutPackage));
        assertEquals(fileId, detailsApiArgumentCaptor.getValue().getId());

    }


    @Test
    @DisplayName("Returns 404 when the request file is not available")
    void submitForValidationFileNotFound() throws XBRLValidationException {
        // Given
        setupFile("fileId");

        // When
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");
        var resp = controller.submitForValidation(validationRequest, httpRequest);

        // Then
        assertThat(resp.getStatusCode(), is(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("A different owner cannot resubmit a file")
    void submitForValidationForDifferentOwnerIsNotFound() throws XBRLValidationException {
        when(validationRequest.getId()).thenReturn("fileId");
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");
        when(repository.findById("fileId")).thenReturn(Optional.of(requestStatus));
        when(requestStatus.ownerIdentity()).thenReturn("owner-2");

        assertThat(controller.submitForValidation(validationRequest, httpRequest).getStatusCode(),
                is(HttpStatus.NOT_FOUND));
        verify(fileTransferStrategy, never()).getDetails(anyString());
    }

    private void setupFile(String id, File file) {
        when(validationRequest.getId()).thenReturn(id);

        var maybeFile = Optional.ofNullable(file);
        var maybeFileDetails = maybeFile.map(f -> new FileDetailsApi());
        when(fileTransferStrategy.getDetails(id)).thenReturn(maybeFileDetails);
        if (maybeFile.isPresent()) {
            ReflectionTestUtils.setField(maybeFileDetails.get(), "id", id);
        }
    }

    private void setupFile(String id) {
        setupFile(id, null);
    }

    @Test
    @DisplayName("When a file that is requested is not present 404 is returned")
    void getStatusNotFound() {
        // Given
        var fileId = "FileID";
        when(repository.findById(fileId)).thenReturn(Optional.empty());

        // When
        var resp = controller.getStatus(fileId, httpRequest);

        // Then
        assertThat(resp.getStatusCode(), is(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("When a file is present, 200 is returned along with the request status")
    void getStatus() {
        // Given
        var fileId = "FileID";
        when(repository.findById(fileId)).thenReturn(Optional.of(requestStatus));
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");
        when(requestStatus.ownerIdentity()).thenReturn("owner-1");

        // When
        var resp = controller.getStatus(fileId, httpRequest);

        // Then
        assertThat(resp.getStatusCode(), is(HttpStatus.OK));
        assertThat(resp.getBody(), instanceOf(RequestStatus.class));
    }

    @Test
    @DisplayName("Status for a different owner is not found")
    void getStatusForDifferentOwnerIsNotFound() {
        when(repository.findById("fileId")).thenReturn(Optional.of(requestStatus));
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");
        when(requestStatus.ownerIdentity()).thenReturn("owner-2");

        assertThat(controller.getStatus("fileId", httpRequest).getStatusCode(), is(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("Status owner identity is not included in the API response")
    void ownerIdentityIsNotSerialized() throws Exception {
        RequestStatus ownedStatus = new RequestStatus("fileId", "name", STATE_PENDING, null,
                null, null, "owner-1");

        String json = new ObjectMapper().writeValueAsString(ownedStatus);

        assertThat(json, not(containsString("ownerIdentity")));
        assertThat(json, not(containsString("owner-1")));
    }

    @Test
    @DisplayName("Render xhtml as pdf")
    void render() {
        byte[] expectedBytes = "hello".getBytes();

        // Given
        setupOwnedStatus("fileId", "owner-1");
        when(fileTransferStrategy.get(anyString())).thenReturn(Optional.of(new File(null, null, new byte[]{})));
        when(environmentReader.getMandatoryString(anyString())).thenReturn("anything");
        when(restTemplate.postForObject(anyString(), anyMap(), any())).thenReturn(expectedBytes);

        // When
        var actual = controller.render("fileId", httpRequest);

        // Then
        assertThat(actual.getStatusCode(), is(HttpStatus.OK));
        assertThat(actual.getHeaders().getContentType(), is(equalTo(MediaType.APPLICATION_PDF)));
        assertThat(actual.getBody(), is(equalTo(expectedBytes)));
        verify(fileTransferStrategy).get(anyString());
        verify(restTemplate).postForObject(anyString(), anyMap(), any());
    }

    @Test
    @DisplayName("Returns 404 when the request file is not available on render")
    void renderFileNotFound() {
        // Given
        setupOwnedStatus("fileId", "owner-1");
        when(fileTransferStrategy.get(anyString())).thenReturn(Optional.empty());

        // When
        var actual = controller.render("fileId", httpRequest);

        // Then
        assertThat(actual.getStatusCode(), is(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("A different owner cannot render a file")
    void renderForDifferentOwnerIsNotFound() {
        when(repository.findById("fileId")).thenReturn(Optional.of(requestStatus));
        when(requestStatus.ownerIdentity()).thenReturn("owner-2");
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("owner-1");

        assertThat(controller.render("fileId", httpRequest).getStatusCode(), is(HttpStatus.NOT_FOUND));
        verify(fileTransferStrategy, never()).get(anyString());
    }

    @Test
    @DisplayName("Throws MissingEnvironmentVariableException when missing Ixbrl to pdf uri env var on render")
    void renderMissingEnvironmentVariableException() {
        // Given

        // When
        setupOwnedStatus("fileId", "owner-1");
        when(fileTransferStrategy.get(anyString())).thenReturn(Optional.of(new File(null, null, "hello".getBytes())));
        when(environmentReader.getMandatoryString(anyString())).thenReturn(null);

        // Then
        assertThrows(MissingEnvironmentVariableException.class, () -> controller.render("fileId", httpRequest));
    }

    @Test
    @DisplayName("Throws RestClientException on render")
    void renderRestClientException() {
        // Given
        setupOwnedStatus("fileId", "owner-1");
        when(fileTransferStrategy.get(anyString())).thenReturn(Optional.of(new File(null, null, "hello".getBytes())));
        when(environmentReader.getMandatoryString(anyString())).thenReturn("anything");
        when(restTemplate.postForObject(anyString(), anyMap(), any())).thenThrow(new RestClientException("anything"));

        // When

        // Then
        assertThrows(RestClientException.class, () -> controller.render("fileId", httpRequest));
    }

    @Test
    @DisplayName("Exception handler for no body returns bad request")
    void noBodyException() {
        // Given

        // When
        ResponseEntity<?> response = controller.noBodyException();

        // Then
        assertThat(response.getStatusCode(), is(equalTo(HttpStatus.BAD_REQUEST)));
        assertThat(response.getBody(), is(equalTo("Request required a body")));
    }

    @Test
    @DisplayName("Exception handler when response")
    void responseException() {
        // Given

        // When
        ResponseEntity<?> response = controller.responseException(new ResponseException());

        // Then
        assertThat(response.getStatusCode(), is(equalTo(HttpStatus.BAD_REQUEST)));
        assertThat((String) response.getBody(), containsString("Api Response failed.")); //
    }

    @Test
    @DisplayName("Exception handler when response")
    void validationException() {
        // Given

        // When
        ResponseEntity<?> response = controller.validationException();

        // Then
        assertThat(response.getStatusCode(), is(equalTo(HttpStatus.BAD_REQUEST)));
        assertThat(response.getBody(), is(equalTo("Validation failed")));
    }

    @Test
    @DisplayName("Exception handler logs error and returns 500")
    void exceptionHandler() {
        // Given
        Exception e = new Exception();

        // When
        ResponseEntity<?> response = controller.exceptionHandler(e);

        // Then
        verify(logger).error("Unhandled exception", e);
        assertThat(response.getStatusCode(), is(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @Test
    @DisplayName("Test to delete files from S3 bucket & mongodb")
    void deleteFiles() {
        // Given
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("service-1");
        when(authenticationHelper.getAuthorisedIdentityType(httpRequest)).thenReturn("key");
        when(authenticationHelper.isApiKeyIdentityType("key")).thenReturn(true);
        when(authenticationHelper.isKeyElevatedPrivilegesAuthorised(httpRequest)).thenReturn(true);

        // When
        ResponseEntity<?> response = controller.delete(httpRequest);

        // Then
        Assertions.assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
        verify(accountMaintenanceService, times(1)).deleteCompleteSubmissions();
    }

    @Test
    @DisplayName("Cleanup is forbidden for a non-elevated caller")
    void deleteFilesForbiddenForNonElevatedCaller() {
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("service-1");
        when(authenticationHelper.getAuthorisedIdentityType(httpRequest)).thenReturn("key");
        when(authenticationHelper.isApiKeyIdentityType("key")).thenReturn(true);
        when(authenticationHelper.isKeyElevatedPrivilegesAuthorised(httpRequest)).thenReturn(false);

        ResponseEntity<?> response = controller.delete(httpRequest);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(accountMaintenanceService, never()).deleteCompleteSubmissions();
    }

    @Test
    @DisplayName("Status callback is forbidden for a non-elevated caller")
    void saveStatusForbiddenForNonElevatedCaller() {
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("service-1");
        when(authenticationHelper.getAuthorisedIdentityType(httpRequest)).thenReturn("key");
        when(authenticationHelper.isApiKeyIdentityType("key")).thenReturn(true);
        when(authenticationHelper.isKeyElevatedPrivilegesAuthorised(httpRequest)).thenReturn(false);

        ResponseEntity<Void> response = controller.saveStatus("fileId", new Results(), httpRequest);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(accountValidationStrategy, never()).saveResults(anyString(), any());
    }

    @Test
    @DisplayName("Status callback is accepted for an elevated API key")
    void saveStatusAllowedForElevatedCaller() {
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn("service-1");
        when(authenticationHelper.getAuthorisedIdentityType(httpRequest)).thenReturn("key");
        when(authenticationHelper.isApiKeyIdentityType("key")).thenReturn(true);
        when(authenticationHelper.isKeyElevatedPrivilegesAuthorised(httpRequest)).thenReturn(true);

        ResponseEntity<Void> response = controller.saveStatus("fileId", new Results(), httpRequest);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(accountValidationStrategy).saveResults(anyString(), any());
    }

    private void setupOwnedStatus(String fileId, String ownerIdentity) {
        when(repository.findById(fileId)).thenReturn(Optional.of(requestStatus));
        when(requestStatus.ownerIdentity()).thenReturn(ownerIdentity);
        when(authenticationHelper.getAuthorisedIdentity(httpRequest)).thenReturn(ownerIdentity);
    }

    @Test
    @DisplayName("Exception handler when delete complete submission activity failed and returns 500")
    void deleteCompleteSubExceptionHandler() {

        ResponseEntity<?> response = controller.deleteCompleteSubException();

        // Then
        assertThat(response.getStatusCode(), is(equalTo(HttpStatus.INTERNAL_SERVER_ERROR)));
        assertThat(response.getBody(), is(equalTo("Delete complete submission activity failed")));
    }

}