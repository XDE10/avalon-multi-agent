#!/usr/bin/env bash
# Offline suites use rule bots or explicitly configured local provider fixtures.
export AVALON_PROVIDER=glm GLM_API_KEY='' OPENCODE_GO_API_KEY='' JUFLOW_API_KEY=''
export AVALON_DEEPSEEK_FALLBACK_ENABLED=0 AVALON_AUDIT_PRIVATE_PROMPTS=0 AVALON_AUDIT_FILE=''
