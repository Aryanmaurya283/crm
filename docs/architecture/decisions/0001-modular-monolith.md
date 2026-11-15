# 0001: A modular monolith, not microservices

**Status:** accepted

## Context
A small team builds and runs the CRM. Expected load is tens of requests per second. Features are closely linked: a deal change affects the feed, notifications, targets and reports.

## Decision
One Spring Boot application, split into packages by business area (`identity`, `crm`, `activity`, `live`, `reporting`, `shared`):
- each module owns its tables and exposes services;
- side effects such as feed entries and notifications flow through the event log, not through direct calls into other modules' internals.

## Consequences
- One build, one deployment and one database transaction per request. Cross-module operations stay consistent without distributed transactions.
- Debugging is a single stack trace and log stream.
- A module that later needs to scale or deploy on its own (for example email delivery or reporting) can be extracted as a service, because its boundary already exists. That service could be written in Go.
- The discipline is enforced by code review, not by the network. Package-level boundary tests (ArchUnit or Spring Modulith) can be added to enforce it automatically.

## Alternatives considered
- **Microservices from day one.** Rejected: network failures, distributed data, and a deployment platform to run, with no benefit at this scale.
