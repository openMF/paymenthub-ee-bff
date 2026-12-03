package org.apache.fineract.api;

import org.apache.fineract.operations.ErrorCode;
import org.apache.fineract.operations.ErrorCodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/errorcode")
public class ErrorCodesCRUDApi {

    private Logger logger = LoggerFactory.getLogger(this.getClass());

    @Autowired
    private ErrorCodeRepository errorCodesRepository;

    @PostMapping("/")
    public ErrorCode addErrorCode(@RequestBody ErrorCode errorCode) {
        ErrorCode response = errorCodesRepository.save(errorCode);
        return response;
    }

    @GetMapping("/")
    public List<ErrorCode> getAllErrorCode() {
        List<ErrorCode> errorCodes = new ArrayList<>();
        errorCodesRepository.findAll().forEach(errorCodes::add);
        return errorCodes;
    }

    @GetMapping("/{id}")
    public ResponseEntity<ErrorCode> getSpecificErrorCode(@PathVariable Long id) {
        return ResponseEntity.of(errorCodesRepository.findById(id));
    }

    @GetMapping("/filter")
    public List<ErrorCode> getErrorCodeByFilter(@RequestParam("by") String filterType, @RequestParam("value") Object value) {
        switch (filterType){
            case "errorCode":
                return errorCodesRepository.getErrorCodesByErrorCode(value.toString());
            case "recoverable":
                boolean option = value.toString().equals("true");
                return errorCodesRepository.getErrorCodesByRecoverable(option);
            case "transactionType":
                return errorCodesRepository.getErrorCodesByTransactionType(value.toString());
            default:
                return null;
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<ErrorCode> updateErrorCode(@PathVariable Long id, @RequestBody ErrorCode errorCode) {
        // an update of an unknown id used to create it
        if (!errorCodesRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        errorCode.setId(id);
        return ResponseEntity.ok(errorCodesRepository.save(errorCode));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ErrorCode> deleteErrorCode(@PathVariable Long id) {
        Optional<ErrorCode> errorCode = errorCodesRepository.findById(id);
        errorCode.ifPresent(found -> errorCodesRepository.deleteById(id));
        return ResponseEntity.of(errorCode);
    }
}
