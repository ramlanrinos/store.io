package io.store.order.web;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import io.store.order.client.DependencyUnavailableException;
import io.store.order.client.InsufficientStockException;
import io.store.order.client.PaymentRejectedException;
import io.store.order.order.CheckoutFailedException;
import io.store.order.order.CheckoutInProgressException;
import io.store.order.order.EmptyCartException;
import io.store.order.order.IdempotencyKeyReusedException;
import io.store.order.order.OrderNotAdvanceableException;
import io.store.order.order.OrderNotCancellableException;
import io.store.order.order.OrderNotFoundException;
import io.store.order.order.OrderNotPayableException;

/** Turns exceptions into RFC 7807 problem details (application/problem+json). */
@RestControllerAdvice
public class GlobalExceptionHandler {

    public record FieldProblem(String field, String message) {
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleValidation(HandlerMethodValidationException ex) {
        List<FieldProblem> errors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new FieldProblem(result.getMethodParameter().getParameterName(),
                                error.getDefaultMessage())))
                .toList();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed.");
        problem.setTitle("Invalid request");
        problem.setProperty("errors", errors);
        return problem;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "The parameter '" + ex.getName() + "' has the wrong type.");
        problem.setTitle("Invalid request");
        return problem;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleBodyValidation(MethodArgumentNotValidException ex) {
        List<FieldProblem> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldProblem(error.getField(), error.getDefaultMessage()))
                .toList();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed.");
        problem.setTitle("Invalid request");
        problem.setProperty("errors", errors);
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableBody(HttpMessageNotReadableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "The request body is missing or is not valid JSON.");
        problem.setTitle("Invalid request");
        return problem;
    }

    @ExceptionHandler(EmptyCartException.class)
    public ProblemDetail handleEmptyCart(EmptyCartException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setTitle("Cart is empty");
        return problem;
    }

    @ExceptionHandler(OrderNotFoundException.class)
    public ProblemDetail handleOrderNotFound(OrderNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Order not found");
        return problem;
    }

    @ExceptionHandler(OrderNotAdvanceableException.class)
    public ProblemDetail handleNotAdvanceable(OrderNotAdvanceableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Order cannot move forward");
        return problem;
    }

    @ExceptionHandler(OrderNotCancellableException.class)
    public ProblemDetail handleNotCancellable(OrderNotCancellableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Order cannot be cancelled");
        return problem;
    }

    /** The Idempotency-Key header is required on checkout. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ProblemDetail handleMissingHeader(MissingRequestHeaderException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "The " + ex.getHeaderName() + " header is required.");
        problem.setTitle("Missing header");
        return problem;
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    public ProblemDetail handleKeyReused(IdempotencyKeyReusedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setTitle("Idempotency key reused");
        return problem;
    }

    @ExceptionHandler(CheckoutInProgressException.class)
    public ProblemDetail handleCheckoutInProgress(CheckoutInProgressException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Checkout in progress");
        return problem;
    }

    @ExceptionHandler(CheckoutFailedException.class)
    public ProblemDetail handleCheckoutFailed(CheckoutFailedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Checkout already failed");
        return problem;
    }

    @ExceptionHandler(OrderNotPayableException.class)
    public ProblemDetail handleNotPayable(OrderNotPayableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Order cannot be paid");
        return problem;
    }

    /** Payment refused the attempt (for example a live payment already exists). */
    @ExceptionHandler(PaymentRejectedException.class)
    public ProblemDetail handlePaymentRejected(PaymentRejectedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Payment refused");
        return problem;
    }

    @ExceptionHandler(InvalidWebhookException.class)
    public ProblemDetail handleInvalidWebhook(InvalidWebhookException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
                "The webhook signature or timestamp is not valid.");
        problem.setTitle("Unauthorized");
        return problem;
    }

    /** Not enough stock: 409, with one entry per short product so the page can tell the customer which ones. */
    @ExceptionHandler(InsufficientStockException.class)
    public ProblemDetail handleInsufficientStock(InsufficientStockException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Insufficient stock");
        problem.setProperty("errors", ex.getShortItems());
        return problem;
    }

    /** Cart or Catalog is slow or down: 503 so the caller knows to retry. The text never shows the internal error. */
    @ExceptionHandler(DependencyUnavailableException.class)
    public ProblemDetail handleDependencyUnavailable(DependencyUnavailableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The " + ex.service() + " service could not be reached. Please try again shortly.");
        problem.setTitle(ex.service() + " unavailable");
        return problem;
    }

    @ExceptionHandler(CurrentCustomer.InvalidSubjectException.class)
    public ProblemDetail handleInvalidSubject(CurrentCustomer.InvalidSubjectException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
                "A valid access token is required.");
        problem.setTitle("Unauthorized");
        return problem;
    }
}
