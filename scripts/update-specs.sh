#!/bin/bash

# Ezkey OpenAPI Specifications Update Script
# This script centralizes the management of OpenAPI specifications for all Ezkey projects.
# It never creates git symlinks (mode 120000). Consumers either read specs/ directly or
# receive a physical copy (Admin UI committed copy; ezkey-org portal copies
# are gitignored and synced at update/deploy time). See specs/README.md (#833).

set -e  # Exit on any error

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration
PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SPECS_DIR="$PROJECT_ROOT/specs"
ADMIN_API_URL="http://localhost:9080/api-docs"
AUTH_API_URL="http://localhost:8080/api-docs"
INTEGRATION_API_URL="http://localhost:7080/api-docs"

# Function to print colored output
print_status() {
    echo -e "${BLUE}[INFO]${NC} $1"
}

print_success() {
    echo -e "${GREEN}[SUCCESS]${NC} $1"
}

print_warning() {
    echo -e "${YELLOW}[WARNING]${NC} $1"
}

print_error() {
    echo -e "${RED}[ERROR]${NC} $1"
}

# Function to check if a URL is accessible
check_api_availability() {
    local url=$1
    local api_name=$2
    
    if curl -s --connect-timeout 5 "$url" > /dev/null 2>&1; then
        return 0
    else
        print_error "$api_name is not accessible at $url"
        print_warning "Make sure the API is running before updating specifications"
        return 1
    fi
}

# Function to download (or copy a generated file) and validate a specification.
# Optional third argument: a local file produced from code (--admin-from-build, #698).
update_spec() {
    local api_name=$1
    local url=$2
    local source_file=${3:-}
    local spec_file="$SPECS_DIR/$api_name/openapi-spec.json"
    local backup_file="$spec_file.backup"
    
    print_status "Updating $api_name specification..."
    
    # Check if API is available
    if [ -z "$source_file" ] && ! check_api_availability "$url" "$api_name"; then
        return 1
    fi
    
    # Create backup if file exists
    if [ -f "$spec_file" ]; then
        cp "$spec_file" "$backup_file"
        print_status "Backup created: $(basename "$backup_file")"
    fi
    
    # Download new specification (or take the file generated from code)
    local fetched=false
    if [ -n "$source_file" ]; then
        cp "$source_file" "$spec_file" && fetched=true
    elif curl -s "$url" -o "$spec_file"; then
        fetched=true
    fi
    if [ "$fetched" = true ]; then
        # Validate and format JSON if jq is available
        if command -v jq > /dev/null 2>&1; then
            if jq empty "$spec_file" 2>/dev/null; then
                if [ "$api_name" = "auth-api" ] || [ "$api_name" = "integration-api" ]; then
                    # Host-neutral canonical spec: strip Springdoc/annotation servers.
                    # Deployment hosts belong in package-*-api-cloudflare-schema.sh.
                    jq 'del(.servers)' "$spec_file" | tr -d '\r' > "$spec_file.tmp" && mv "$spec_file.tmp" "$spec_file"
                    print_status "Normalized $api_name: removed top-level servers"
                fi
                # Format JSON with proper indentation for better readability
                jq . "$spec_file" | tr -d '\r' > "$spec_file.tmp" && mv "$spec_file.tmp" "$spec_file"
                print_success "$api_name specification updated, validated, and formatted"
            else
                print_error "Downloaded $api_name specification is not valid JSON"
                # Restore backup
                if [ -f "$backup_file" ]; then
                    mv "$backup_file" "$spec_file"
                    print_warning "Restored backup for $api_name"
                fi
                return 1
            fi
        else
            if [ "$api_name" = "auth-api" ] || [ "$api_name" = "integration-api" ]; then
                print_error "jq is required to normalize the $api_name canonical spec (strip servers)"
                if [ -f "$backup_file" ]; then
                    mv "$backup_file" "$spec_file"
                    print_warning "Restored backup for $api_name"
                fi
                return 1
            fi
            print_success "$api_name specification updated (validation and formatting skipped - jq not available)"
            print_warning "Consider installing jq for JSON validation and formatting"
        fi
        
        # Dispatch physical copies where consumers cannot read specs/ directly
        update_project_copies "$api_name" "$spec_file"
        
    else
        print_error "Failed to download $api_name specification"
        # Restore backup
        if [ -f "$backup_file" ]; then
            mv "$backup_file" "$spec_file"
            print_warning "Restored backup for $api_name"
        fi
        return 1
    fi
}

# Physical copies only (never symlinks). Mobile, SDK, and demo-device read specs/ directly.
update_project_copies() {
    local api_name=$1
    local spec_file=$2
    
    case $api_name in
        "admin-api")
            print_status "Updating admin-api committed copies..."
            # Admin UI Docker build context is the module folder only — committed copy + CI cmp.
            update_copy "$spec_file" "ezkey-admin-ui/openapi-spec.json"
            ;;
        "auth-api")
            # Mobile Orval, SDK openapi-generator, and demo-device Maven read specs/auth-api/
            # directly — no dispatched file.
            ;;
        "integration-api")
            # Portal consumer copy under sites/ezkey-org/api-specs/ (synced below).
            ;;
    esac

    # Portal assets are committed physical copies; always refresh from canonical specs/.
    if [ -f "$SPECS_DIR/admin-api/openapi-spec.json" ] \
        && [ -f "$SPECS_DIR/auth-api/openapi-spec.json" ] \
        && [ -f "$SPECS_DIR/integration-api/openapi-spec.json" ]; then
        print_status "Syncing sites/ezkey-org/api-specs/ (committed portal copies)..."
        bash "$PROJECT_ROOT/scripts/sync-ezkey-org-api-specs.sh"
    fi
}

# Always copy — never ln. Keeps Windows (core.symlinks=false) and Linux identical.
update_copy() {
    local source=$1
    local target=$2
    local target_dir
    target_dir=$(dirname "$target")
    
    mkdir -p "$PROJECT_ROOT/$target_dir"
    # Replace a leftover symlink with a real file if present
    rm -f "$PROJECT_ROOT/$target"
    cp "$source" "$PROJECT_ROOT/$target"
    print_status "Copied to $target"
}

# Admin API spec from code, no stack (#698): the drift test boots the real AdminApplication on a
# Testcontainers PostgreSQL and always writes /api-docs to target/ before it compares. Its
# failure is the drift we are refreshing, so test failures are ignored here; a missing file is not.
generate_admin_spec_from_build() {
    local generated="$PROJECT_ROOT/ezkey-admin-api/target/openapi/admin-api-openapi-spec.json"
    rm -f "$generated"
    print_status "Generating admin-api specification from code (Maven + Docker for Testcontainers)..."
    (cd "$PROJECT_ROOT" && mvn -B -ntp -q test -pl ezkey-admin-api -am \
        -Dtest=AdminOpenApiSpecDriftTest -Dsurefire.failIfNoSpecifiedTests=false \
        -Dmaven.test.failure.ignore=true -Dcheckstyle.skip=true -Dspotless.check.skip=true \
        -Djacoco.skip=true) || true
    if [ ! -s "$generated" ]; then
        print_error "No generated document at $generated (is Docker running? the test skips without it)"
        return 1
    fi
    ADMIN_GENERATED_SPEC="$generated"
}

# Function to show help
show_help() {
    echo "Ezkey OpenAPI Specifications Update Script"
    echo ""
    echo "Usage: $0 [OPTIONS]"
    echo ""
    echo "Options:"
    echo "  --admin-only    Update only admin-api specification"
    echo "  --admin-from-build Update admin-api from code (no stack; needs Maven and Docker, #698)"
    echo "  --auth-only     Update only auth-api specification"
    echo "  --integration-only Update only integration-api specification"
    echo "  --all           Update all specifications (default)"
    echo "  --help          Show this help message"
    echo ""
    echo "Examples:"
    echo "  $0                    # Update all specifications"
    echo "  $0 --admin-only       # Update only admin-api"
    echo "  $0 --admin-from-build # Regenerate admin-api from code, as CI checks it"
    echo "  $0 --auth-only        # Update only auth-api"
    echo "  $0 --integration-only # Update only integration-api"
    echo ""
    echo "Prerequisites:"
    echo "  - APIs must be running on localhost:9080 (admin), localhost:8080 (auth), and localhost:7080 (integration) as needed"
    echo "  - curl must be available for downloading specifications"
    echo "  - jq is required for auth-api and integration-api (host-neutral normalize) and recommended for other APIs"
    echo ""
    echo "Does not create git symlinks. See specs/README.md (#833)."
    echo ""
    echo "Auth API and Integration API: top-level servers are stripped after fetch. Package the"
    echo "community Cloudflare artifacts with ./scripts/package-auth-api-cloudflare-schema.sh or"
    echo "./scripts/package-integration-api-cloudflare-schema.sh (does not upload)."
}

# Main function
main() {
    local update_admin=true
    local update_auth=true
    local update_integration=true
    local admin_from_build=false
    
    # Parse command line arguments
    while [[ $# -gt 0 ]]; do
        case $1 in
            --admin-only)
                update_admin=true
                update_auth=false
                update_integration=false
                shift
                ;;
            --admin-from-build)
                update_admin=true
                update_auth=false
                update_integration=false
                admin_from_build=true
                shift
                ;;
            --auth-only)
                update_admin=false
                update_auth=true
                update_integration=false
                shift
                ;;
            --integration-only)
                update_admin=false
                update_auth=false
                update_integration=true
                shift
                ;;
            --all)
                update_admin=true
                update_auth=true
                update_integration=true
                shift
                ;;
            --help)
                show_help
                exit 0
                ;;
            *)
                print_error "Unknown option: $1"
                show_help
                exit 1
                ;;
        esac
    done
    
    print_status "Starting Ezkey OpenAPI specifications update..."
    print_status "Project root: $PROJECT_ROOT"
    print_status "Specs directory: $SPECS_DIR"
    
    # Ensure specs directory exists
    mkdir -p "$SPECS_DIR/admin-api" "$SPECS_DIR/auth-api" "$SPECS_DIR/integration-api"
    
    local success_count=0
    local total_count=0
    
    # Update admin-api specification
    if [ "$update_admin" = true ]; then
        total_count=$((total_count + 1))
        if [ "$admin_from_build" = true ]; then
            if generate_admin_spec_from_build \
                && update_spec "admin-api" "$ADMIN_API_URL" "$ADMIN_GENERATED_SPEC"; then
                success_count=$((success_count + 1))
            fi
        elif update_spec "admin-api" "$ADMIN_API_URL"; then
            success_count=$((success_count + 1))
        fi
    fi
    
    # Update auth-api specification
    if [ "$update_auth" = true ]; then
        total_count=$((total_count + 1))
        if update_spec "auth-api" "$AUTH_API_URL"; then
            success_count=$((success_count + 1))
        fi
    fi

    # Update integration-api specification
    if [ "$update_integration" = true ]; then
        total_count=$((total_count + 1))
        if update_spec "integration-api" "$INTEGRATION_API_URL"; then
            success_count=$((success_count + 1))
        fi
    fi
    
    # Summary
    echo ""
    if [ $success_count -eq $total_count ]; then
        print_success "All specifications updated successfully! ($success_count/$total_count)"
        print_status "You can now build demo projects and SDKs with updated specifications"
    else
        print_warning "Some specifications failed to update ($success_count/$total_count)"
        print_status "Check that APIs are running and accessible"
        exit 1
    fi
}

# Run main function with all arguments
main "$@"
