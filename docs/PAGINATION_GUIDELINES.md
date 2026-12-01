# Pagination and Sorting Guidelines

## Overview

This document describes the standardized approach for implementing pagination and sorting in Ezkey REST APIs. This pattern ensures consistency, maintainability, and adherence to Spring Boot best practices.

**Admin API policy:** Operator **list** and **search** endpoints are paginated (`Pageable` → `Page<T>`). Do not add unpaginated full-`List` responses for Admin console collection screens (tenants, API keys, encryption keys, re-encryption batches, and peers).

**Admin API page-size contract (#1586 E1):** default `size` is 20 and the maximum is 100
(`AdminPaginationConfig.MAX_PAGE_SIZE`, the single source). `size > 100` on any paginated Admin
API read returns **400** `application/problem+json` with type
`https://ezkey.io/problems/admin/page-size-exceeded` and `parameters` (`maximum`, `requested`).
Reason: a silent clamp let a client mistake a truncated page for the whole set (campaign 09, C09).
An omitted, zero, negative or non-numeric `size` keeps Spring Data's fallback to the endpoint
default. The resolver clamp at 100 stays as a safety net only. Server-side pagination of the Admin
UI combined enrollment buckets is deferred (P2 issue to come). Clients read totals from
`page.totalElements`, never by counting a page of rows.

## Standard Pattern

### Controller Layer

**Pattern**: Use `Pageable` directly in controller method signatures with `@PageableDefault` annotation.

```java
@GetMapping
public ResponseEntity<Page<EntityDto>> search(
    // ... filter parameters ...
    @ParameterObject
    @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
    Pageable pageable) {
    
    Page<EntityDto> results = service.findByFilters(..., pageable)
        .map(mapper::toDto);
    
    return ResponseEntity.ok(results);
}
```

**Key Points**:
- `@PageableDefault` defines default values (size, sort field, direction)
- `@ParameterObject` (SpringDoc) automatically documents `page`, `size`, and `sort` parameters in Swagger
- Spring Boot automatically resolves `?page=0&size=20&sort=field,direction` into `Pageable`
- No manual `PageRequest.of()` construction needed
- `size` above 100 is refused with 400 `page-size-exceeded` by `AdminPaginationConfig` (Admin API); do not add per-controller size checks

### Service Layer

**Pattern**: Use `Specification` with `JpaSpecificationExecutor` for dynamic queries.

```java
@Transactional(readOnly = true)
public Page<Entity> findByFilters(
    // ... filter parameters ...
    Pageable pageable) {
    
    Specification<Entity> spec = (root, query, cb) -> {
        List<Predicate> predicates = new ArrayList<>();
        
        // Add filter predicates based on non-null parameters
        if (filterParam != null) {
            predicates.add(cb.equal(root.get("field"), filterParam));
        }
        
        // Apply default sort ONLY if pageable is unsorted
        if (pageable.getSort().isUnsorted()) {
            query.orderBy(cb.desc(root.get("createdAt")));
        }
        
        return cb.and(predicates.toArray(new Predicate[0]));
    };
    
    return repository.findAll(spec, pageable);
}
```

**Key Points**:
- Default sort is applied in `Specification`, not in controller
- Only apply default sort if `pageable.getSort().isUnsorted()`
- This allows dynamic sorting from API while providing sensible defaults

### Repository Layer

**Pattern**: Extend `JpaSpecificationExecutor` to enable `Specification` support.

```java
@Repository
public interface EntityRepository 
    extends JpaRepository<Entity, Integer>, JpaSpecificationExecutor<Entity> {
    // No custom findByFilters method needed - use findAll(Specification, Pageable)
}
```

**Key Points**:
- `JpaSpecificationExecutor` provides `findAll(Specification<T>, Pageable)` method
- No need for `@Query` annotations for dynamic filtering
- More flexible and maintainable than JPQL queries

## API Usage Examples

### Basic Pagination

```
GET /api/v1/entities?page=0&size=20
```

### Sorting

```
GET /api/v1/entities?sort=fieldName,asc
GET /api/v1/entities?sort=fieldName,desc
GET /api/v1/entities?sort=createdAt,desc&sort=id,asc  # Multiple sorts
```

### Combined Filters, Pagination, and Sorting

```
GET /api/v1/entities?status=PENDING&page=0&size=10&sort=authAttemptId,asc
```

## Default Values

**Standard Defaults**:
- `page`: 0 (zero-based)
- `size`: 20
- `sort`: `createdAt,DESC` (newest first)

**Rationale**:
- Size of 20 balances performance and usability
- Sorting by creation date descending shows most recent items first (operational relevance)
- These values are reasonable defaults that rarely need to change

## Constants vs Configuration

**Decision**: Use `@PageableDefault` with hardcoded values (standard Spring Boot practice).

**Rationale**:
- Standard Spring Boot approach
- Values (20, createdAt DESC) are reasonable and unlikely to change
- Simpler and more maintainable than externalizing via `@ConfigurationProperties`
- Can be externalized later without breaking changes if needed

## Validation

### Pageable Validation

Spring Data resolves `Pageable` leniently: a negative `page` becomes 0, and a `size` below 1 or
non-numeric falls back to the endpoint default.

The Admin API maximum is enforced once, in `AdminPaginationConfig` (Admin API): an interceptor
refuses `size > 100` on every handler that takes a `Pageable` (400 `page-size-exceeded`, see
Overview), and the resolver clamp (`setMaxPageSize(100)`) remains as a safety net. Springdoc
publishes `maximum: 100` and the 400 on each paginated operation through
`AdminPageSizeOpenApiCustomizer`. Do not add a `ValidatedPageable` wrapper or per-endpoint
`@Max` on `size`.

**Note**: For nested validation, ensure `@Valid` is used correctly and that `@ExceptionHandler(MethodArgumentNotValidException.class)` handles nested validation errors properly.

## Swagger/OpenAPI Documentation

### Using @ParameterObject

The `@ParameterObject` annotation from SpringDoc automatically documents pagination parameters:

```java
@ParameterObject Pageable pageable
```

This generates Swagger documentation for:
- `page` (integer, default: 0)
- `size` (integer, default: 20)
- `sort` (array of strings, e.g., ["field,direction"])

### Operation Documentation

Include sorting examples in `@Operation` description:

```java
@Operation(
    summary = "Search entities",
    description = "... Supports dynamic sorting via ?sort=field,direction "
        + "(e.g., ?sort=authAttemptId,asc). Default sort is by creation date descending.")
```

Document sortable fields in the method javadoc:

```java
/**
 * <p><b>Pagination and Sorting:</b>
 * <ul>
 *   <li>Use <code>?page=0&size=20</code> for pagination
 *   <li>Use <code>?sort=field,direction</code> for sorting
 *   <li>Sortable fields: field1, field2, field3
 * </ul>
 */
```

## Testing

### Unit Tests

Test pagination and sorting behavior:

```java
@Test
void search_ShouldSupportDynamicSorting() {
    Pageable pageable = PageRequest.of(0, 20, 
        Sort.by(Sort.Direction.ASC, "authAttemptId"));
    
    // ... test implementation
}
```

### Bruno Collections

Update Bruno requests under `bruno/` to include:
- `sort` parameter in query parameters (disabled by default)
- Examples in description showing sorting usage
- Test scripts that validate pagination structure

## Migration Checklist

When migrating existing endpoints:

1. ✅ Replace `int page, int size` with `Pageable pageable` in controller
2. ✅ Add `@PageableDefault` with appropriate defaults
3. ✅ Add `@ParameterObject` for Swagger documentation
4. ✅ Remove manual `PageRequest.of()` construction
5. ✅ Remove manual size validation (or move to custom validator if needed)
6. ✅ Update service to use `Specification` if not already using it
7. ✅ Ensure repository extends `JpaSpecificationExecutor`
8. ✅ Update default sort logic in `Specification` (only if unsorted)
9. ✅ Update unit tests to use `Pageable`
10. ✅ Add tests for dynamic sorting
11. ✅ Update Bruno collections with `sort` parameter
12. ✅ Update Swagger documentation

## Examples in Codebase

**Reference Implementations**:
- `AuthAttemptController.search()` - Standardized pagination with filters
- `AuditLogController.getAuditLogs()` - Standardized pagination with filters
- `AuthAttemptService.findByFilters()` - Specification-based service
- `AuditLogService.findByFilters()` - Specification-based service

## Best Practices Summary

1. **Controllers**: Use `Pageable` with `@PageableDefault` and `@ParameterObject`
2. **Services**: Use `Specification` with default sort only if unsorted
3. **Repositories**: Extend `JpaSpecificationExecutor` for dynamic queries
4. **Documentation**: Document sortable fields and provide examples
5. **Testing**: Test pagination, sorting, and default values
6. **Bruno**: Include `sort` parameter in collections

## Future Considerations

- If pagination defaults need to be configurable per environment, consider externalizing via `@ConfigurationProperties`
- For very large datasets, consider cursor-based pagination as an alternative
- Monitor performance with different page sizes and adjust defaults if needed










