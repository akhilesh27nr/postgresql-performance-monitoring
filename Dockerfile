# =============================================================================
# PostgreSQL Database Performance & Monitoring System
# Custom PostgreSQL Docker Image
# =============================================================================
# Extends official PostgreSQL 16 to:
#   1. Enable pg_stat_statements (requires shared_preload_libraries)
#   2. Set sensible default configuration
# =============================================================================

FROM postgres:16-alpine

LABEL maintainer="DBA Performance Project"
LABEL description="PostgreSQL 16 with pg_stat_statements enabled for query analysis"

# The postgresql.conf is mounted as a volume in docker-compose.yml
# No additional steps needed — postgres:16-alpine already includes
# pg_stat_statements as a bundled extension

# Healthcheck inherited from compose (pg_isready)
