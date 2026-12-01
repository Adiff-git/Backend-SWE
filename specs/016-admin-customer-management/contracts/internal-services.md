# Internal service contract

The administrator service resolves actor from the controller's authenticated identity and acquires the current User lock through UserService for the target. Check effective Admin exclusion without trusting request fields. AuthSessionService revokes through its existing ordered session lookup in the coordinating transaction. Account suspension and checkout share the account lock. The audit cause is ACCOUNT_SUSPENDED, and the audit text remains administrator-side database history.

Reactivation checks the case reference and source state under the same User lock. It uses the existing ordered session revocation to fence unrevoked legacy sessions and preserve previously revoked rows. The account update and immutable reactivation audit share one transaction.
