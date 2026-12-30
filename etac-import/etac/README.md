# ETAC integration starter
This is a source-code starter, not a complete authentication product. No existing host source was supplied. The implemented slice is a project-scoped audit API and React audit view. Other features are schema/design scaffolding only. No build or integration tests have been run.

## Merge in VS Code
1. Create a Git branch `feature/etac` in the host project and back up the database.
2. Copy frontend files into the host frontend feature directory. Add a route and render `<TrustCenter apiFetch={authenticatedFetch} projectId={selectedProjectId} />`. Supply a stable authenticated fetch wrapper.
3. Copy backend Java classes under the host Spring Boot component scan package; change package declarations accordingly. Requires Spring Web, Security and JDBC starters.
4. Review SQL and choose an unused Flyway version. Add foreign keys matching actual user/project tables. Use a separate migration owner and restrict runtime audit permissions. Apply to a development database only first.
5. Implement ProjectAuditAccess as a Spring bean checking authenticated user, project membership and explicit audit-read permission. The API denies access until this is implemented. Ensure host security requires authentication on `/api/etac/**`.
6. Call AuditService.record from server-side ticket/task operations using the authenticated actor ID and validated project ID. Do not record secrets. Use transaction boundaries consistent with the host.
7. Follow docs/IMPLEMENTATION.md before enabling any authentication changes. Run host Maven tests and frontend build. Test unauthorized and cross-project requests.
