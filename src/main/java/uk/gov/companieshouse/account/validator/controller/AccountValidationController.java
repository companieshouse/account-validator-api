package uk.gov.companieshouse.account.validator.controller;

import static org.springframework.http.MediaType.APPLICATION_PDF;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.Controller;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.client.RestTemplate;
import uk.gov.companieshouse.account.validator.exceptionhandler.DeleteCompleteSubException;
import uk.gov.companieshouse.account.validator.exceptionhandler.MissingEnvironmentVariableException;
import uk.gov.companieshouse.account.validator.exceptionhandler.ResponseException;
import uk.gov.companieshouse.account.validator.exceptionhandler.UriValidationException;
import uk.gov.companieshouse.account.validator.exceptionhandler.XBRLValidationException;
import uk.gov.companieshouse.account.validator.model.content.AccountsDetails;
import uk.gov.companieshouse.account.validator.model.felix.ixbrl.Results;
import uk.gov.companieshouse.account.validator.model.validation.RequestStatus;
import uk.gov.companieshouse.account.validator.model.validation.ValidationRequest;
import uk.gov.companieshouse.account.validator.model.validation.ValidationResponse;
import uk.gov.companieshouse.account.validator.repository.RequestStatusRepository;
import uk.gov.companieshouse.account.validator.service.AccountValidationStrategy;
import uk.gov.companieshouse.account.validator.service.factory.request.status.RequestStatusFactory;
import uk.gov.companieshouse.account.validator.service.file.transfer.FileTransferStrategy;
import uk.gov.companieshouse.account.validator.service.maintenance.AccountMaintenanceService;
import uk.gov.companieshouse.account.validator.security.AuthenticationHelper;
import uk.gov.companieshouse.api.model.felixvalidator.PackageTypeApi;
import uk.gov.companieshouse.api.model.felixvalidator.ValidationStatusApi;
import uk.gov.companieshouse.api.filetransfer.FileDetailsApi;
import uk.gov.companieshouse.environment.EnvironmentReader;
import uk.gov.companieshouse.logging.Logger;

import java.util.HashMap;
import java.util.Map;

@Controller
@RequestMapping("/account-validator/validate")
public class AccountValidationController {

    private static final String IXBRL_TO_PDF_URI_KEY = "IXBRL_TO_PDF_URI";

    private final AccountValidationStrategy accountValidationStrategy;
    private final FileTransferStrategy fileTransferStrategy;
    private final Logger logger;
    private final RequestStatusRepository statusRepository;
    private final RestTemplate restTemplate;
    private final EnvironmentReader environmentReader;
    private final AccountMaintenanceService accountMaintenanceService;
    private final RequestStatusFactory requestStatusFactory;
    private final AuthenticationHelper authenticationHelper;


    @Autowired
    public AccountValidationController(AccountValidationStrategy accountValidationStrategy,
                                       FileTransferStrategy fileTransferStrategy,
                                       Logger logger,
                                       RequestStatusRepository statusRepository,
                                       RestTemplate restTemplate,
                                       EnvironmentReader environmentReader,
                                       AccountMaintenanceService accountMaintenanceService,
                                       RequestStatusFactory requestStatusFactory,
                                       AuthenticationHelper authenticationHelper) {
        this.accountValidationStrategy = accountValidationStrategy;
        this.fileTransferStrategy = fileTransferStrategy;
        this.logger = logger;
        this.statusRepository = statusRepository;
        this.restTemplate = restTemplate;
        this.environmentReader = environmentReader;
        this.accountMaintenanceService = accountMaintenanceService;
        this.requestStatusFactory = requestStatusFactory;
        this.authenticationHelper = authenticationHelper;
    }

    /**
     * Handles the request to validate an accounts file.
     * Starts a background process that will validate the file and save the result in the repository
     * when complete.
     *
     * @param validationRequest the request data
     * @return 404 if no file with that id is found, 200 and PENDING status otherwise
     */
    @PostMapping
    public ResponseEntity<?> submitForValidation(
            @Valid @RequestBody ValidationRequest validationRequest,
            HttpServletRequest request) throws XBRLValidationException {

        var fileId = validationRequest.getId();
        String identity = authenticationHelper.getAuthorisedIdentity(request);
        if (identity == null || identity.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        var existingStatus = statusRepository.findById(fileId);
        if (existingStatus.isPresent()
                && !identity.equals(existingStatus.get().ownerIdentity())) {
            return ValidationResponse.fileNotFound();
        }

        PackageTypeApi packageType = validationRequest.getPackageType();
        String companyNumber = validationRequest.getCompanyNumber();
        AccountsDetails fileContent = new AccountsDetails(packageType, companyNumber);

        Map<String, Object> logInfo = new HashMap<>();
        logInfo.put("fileId", fileId);
        logInfo.put("packageType", packageType);
        logger.debugContext(fileId, "Getting file details", logInfo);

        var optionalFileDetails = fileTransferStrategy.getDetails(fileId);
        if (optionalFileDetails.isEmpty()) {
            return ValidationResponse.fileNotFound();
        }

        FileDetailsApi fileDetails = optionalFileDetails.get();

        RequestStatus pendingStatus = requestStatusFactory.pending(fileId,
                fileDetails.getName(),
                ValidationStatusApi.UPLOADED_TO_FTS,
                identity);
        statusRepository.save(pendingStatus);

        // Asynchronously start validation
        logger.infoContext(fileId, "Sending file to felix.", logInfo);
        accountValidationStrategy.startValidation(fileDetails, fileContent);

        logger.debugContext(fileId, "Returning pending status", logInfo);
        return ValidationResponse.success(pendingStatus);
    }

    /**
     * Checks the status of a validation request by retrieving the status from the repository
     * Can be pending or complete, and a complete request will include the validation result.
     *
     * @param fileId the id of the file for which validation was requested
     * @return 404 if there is no request for a file with that id, 200 and the status otherwise
     */
    @GetMapping("/check/{fileId}")
    ResponseEntity<?> getStatus(@PathVariable("fileId") final String fileId, HttpServletRequest request) {
        var requestStatus = statusRepository.findById(fileId);
        if (requestStatus.isEmpty()
                || !isOwner(authenticationHelper.getAuthorisedIdentity(request), requestStatus.get())) {
            return ValidationResponse.requestNotFound();
        }

        return ValidationResponse.success(requestStatus.get());
    }

    @PatchMapping("/{fileId}")
    ResponseEntity<Void> saveStatus(
            @PathVariable("fileId") final String fileId,
            @RequestBody Results results,
            HttpServletRequest request) {

        if (!isElevatedApiKey(request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        accountValidationStrategy.saveResults(fileId, results);
        return ResponseEntity.ok().build();
    }

    /**
     * Handles the request to transform a iXBRL file stored in S3 to PDF
     * NOTE: getFilename() is overridden as required when posting byte[]
     *
     * @param fileId of remote file
     * @return S3 file as PDF
     */
    @GetMapping(path = "/render/{fileId}")
    public ResponseEntity<?> render(@PathVariable("fileId") String fileId, HttpServletRequest request) {
        var requestStatus = statusRepository.findById(fileId);
        if (requestStatus.isEmpty()
                || !isOwner(authenticationHelper.getAuthorisedIdentity(request), requestStatus.get())) {
            return ValidationResponse.fileNotFound();
        }

        var file = fileTransferStrategy.get(fileId);
        if (file.isEmpty()) {
            return ValidationResponse.fileNotFound();
        }

        String iXbrlToPdfUri = getIxbrlToPDFEnvVal();
        if (StringUtils.isBlank(iXbrlToPdfUri)) {
            throw new MissingEnvironmentVariableException(String.format("Missing '%s' environment variable", IXBRL_TO_PDF_URI_KEY));
        }

        ByteArrayResource contentsAsResource = new ByteArrayResource(file.get().getData()) {
            @Override
            public String getFilename() {
                return "anything";
            }
        };

        MultiValueMap<String, Object> map = new LinkedMultiValueMap<>() {{
            add("instance", contentsAsResource);
        }};

        byte[] bytes = restTemplate.postForObject(iXbrlToPdfUri, map, byte[].class);

        return ResponseEntity.ok().contentType(APPLICATION_PDF).body(bytes);
    }

    /**
     * Handles the exception thrown when the request body is empty
     *
     * @return 400 bad request response
     */
    @ExceptionHandler({HttpMessageNotReadableException.class})
    ResponseEntity<?> noBodyException() {
        return ResponseEntity.badRequest().body("Request required a body");
    }

    /**
     * Handles the exception thrown when there's a response problem
     *
     * @return 400 bad request response
     */
    @ExceptionHandler({ResponseException.class})
    ResponseEntity<?> responseException(ResponseException e) {
        logger.error("Unhandled response exception", e);
        return ResponseEntity.badRequest().body("Api Response failed. " + e.getMessage());
    }

    /**
     * Handles the exception thrown when there's a validation problem
     *
     * @return 400 bad request response
     */
    @ExceptionHandler({UriValidationException.class})
    ResponseEntity<?> validationException() {
        return ResponseEntity.badRequest().body("Validation failed");
    }

    /**
     * Handles all un-caught exceptions
     *
     * @param ex the exception
     * @return 500 internal server error response
     */
    @ExceptionHandler
    ResponseEntity<?> exceptionHandler(Exception ex) {
        logger.error("Unhandled exception", ex);

        return ResponseEntity.internalServerError().build();
    }

    /**
     * Obtain the URL of the Ixbrl to PDF generation service from the environment
     *
     * @return String
     */
    protected String getIxbrlToPDFEnvVal() {
        return environmentReader.getMandatoryString(IXBRL_TO_PDF_URI_KEY);
    }

    /**
     * Handles delete request based on the file status complete.
     * Delete files from S3 bucket & mongodb
     */
    @DeleteMapping("/cleanup-submissions")
    ResponseEntity<Void> delete(HttpServletRequest request) {
        if (!isElevatedApiKey(request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        accountMaintenanceService.deleteCompleteSubmissions();
        return ResponseEntity.noContent().build();
    }

    private boolean isElevatedApiKey(HttpServletRequest request) {
        String identity = authenticationHelper.getAuthorisedIdentity(request);
        return identity != null && !identity.isBlank()
                && authenticationHelper.isApiKeyIdentityType(authenticationHelper.getAuthorisedIdentityType(request))
                && authenticationHelper.isKeyElevatedPrivilegesAuthorised(request);
    }

    private boolean isOwner(String identity, RequestStatus status) {
        return identity != null && identity.equals(status.ownerIdentity());
    }

    /**
     * Handles the exception thrown when there's a validation problem
     *
     * @return 500 internal server error response
     */
    @ExceptionHandler({DeleteCompleteSubException.class})
    ResponseEntity<?> deleteCompleteSubException() {
        return ResponseEntity.internalServerError().body("Delete complete submission activity failed");
    }
}
