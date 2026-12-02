# CoDoc Licensing and Legal Acceptance Framework

Status: local implementation. D01–D20 are approved policy decisions. Exact-byte publication and activation require separate approvals.

Identity authenticates the user. The Legal module owns the approved document registry and evidence of acceptance. Commercial entitlements and billing belong to future modules. No user declaration, API key or legal event grants paid rights.

The account acceptance stores the authenticated user, the exact version and locale, the server timestamp and the channel. The document row captures the canonical text and SHA-256. A new approved text or translation has its own identity. The combined terms use one document type. Privacy remains informational.

The document service owns legal data. The separate routing service has no new network dependency. Serializing release updates and acceptances on a database lock makes edition selection and recording atomic across service instances. Existing account login, refresh, exports and recipient routes keep their normal contracts. D06, D13 and D19 define the approved scope. Future activation depends on release evidence and authorization.

Draft files remain outside runtime production assets. Disabled is the default. Rollback switches the mode to DRAFT and retains version and acceptance rows.

## Future commercial contract

An optional declaration could use PERSONAL, EDUCATIONAL, COMMERCIAL or UNSPECIFIED. A future LicenseGrant should include the verified subject identity, PERSONAL/EDUCATION/COMMERCIAL/ENTERPRISE type, status, validity interval, agreement version, source, allowed capabilities and revocation evidence. Its active state requires an authorized issuer. Payment events belong to the separate billing contract. This ADR introduces neither the future storage schema nor access controls based on declarations, organization names or payment claims.

## Evidence and privacy

Acceptance takes the account ID from the trusted identity flow and stores no IP, user agent or device fingerprint. Anonymous server evidence is a purpose-bound eight-hour proof of the shown edition, scoped to guest author operations. The browser keeps it inside the current guest tab session, and switching to an account clears it. Initial OAuth uses a ten-minute signed ticket in a scoped HttpOnly cookie until a new account is explicitly activated. A verified Google address is required in that flow. The registration transaction and legal insert succeed or roll back together.

## D01–D20 local consolidation

The policy decisions are approved. Exact document bytes, dates, roles, contact and public activation require separate approval. Existing CoDoc accounts may accept voluntarily. The guest guard applies to author operations. Reads, public recipients, RSVP, exports and owner checks keep their existing contracts. The eight-hour code value is testable evidence and remains a release gate under D19.

Private Journey owns its legal scope. Its future approved artifacts, client cache and local confirmation are independent of CoDoc. The existing document-service does not publish Journey documents. Purpose-specific privacy consent uses its own document and event when legally required. An informational privacy document or CoDoc Terms acceptance is insufficient to record that consent. No schema change is needed for the current stage.
