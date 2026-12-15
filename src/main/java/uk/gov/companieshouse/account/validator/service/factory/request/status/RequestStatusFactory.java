package uk.gov.companieshouse.account.validator.service.factory.request.status;

import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import uk.gov.companieshouse.account.validator.model.felix.ixbrl.Results;
import uk.gov.companieshouse.account.validator.model.validation.RequestStatus;
import uk.gov.companieshouse.account.validator.repository.RequestStatusRepository;
import uk.gov.companieshouse.api.model.felixvalidator.ValidationStatusApi;

@Component
public class RequestStatusFactory {

    private final RequestStatusRepository statusRepository;

    @Autowired
    public RequestStatusFactory(
            RequestStatusRepository statusRepository) {
        this.statusRepository = statusRepository;
    }

    public RequestStatus pending(String fileId, String fileName, ValidationStatusApi status) {
        return pending(fileId, fileName, status, null);
    }

    public RequestStatus pending(String fileId, String fileName, ValidationStatusApi status, String ownerIdentity) {
        Results results = new Results();
        results.setValidationStatus(status);
        LocalDateTime now = LocalDateTime.now();
        RequestStatus existingStatus = getExistingStatus(fileId);
        LocalDateTime createdDateTime = existingStatus == null ? now : existingStatus.createdDateTime();
        String owner = existingStatus == null ? ownerIdentity : existingStatus.ownerIdentity();
        return new RequestStatus(fileId, fileName, RequestStatus.STATE_PENDING, results, createdDateTime,
                now, owner);
    }

    public RequestStatus complete(String fileId, String fileName, Results result) {
        LocalDateTime now = LocalDateTime.now(ZoneId.systemDefault());
        RequestStatus existingStatus = getExistingStatus(fileId);
        return new RequestStatus(fileId, fileName, RequestStatus.STATE_COMPLETE, result,
                existingStatus == null ? now : existingStatus.createdDateTime(), now,
                existingStatus == null ? null : existingStatus.ownerIdentity());
    }

    public RequestStatus error(String fileId) {
        LocalDateTime now = LocalDateTime.now(ZoneId.systemDefault());
        RequestStatus existingStatus = getExistingStatus(fileId);
        return new RequestStatus(fileId, "", RequestStatus.STATE_ERROR, null,
                existingStatus == null ? now : existingStatus.createdDateTime(), now,
                existingStatus == null ? null : existingStatus.ownerIdentity());
    }

    public RequestStatus fromResults(String fileId, Results results, String fileName) {
        switch (results.getValidationStatus()) {
            case ERROR:
                return error(fileId);
            case FAILED:
            case OK:
                return complete(fileId, fileName, results);
            default:
                return pending(fileId, fileName, results.getValidationStatus());
        }
    }

    private RequestStatus getExistingStatus(String fileId) {
        return statusRepository.findById(fileId).orElse(null);
    }

}
