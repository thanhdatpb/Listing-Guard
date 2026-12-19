# Local Sponsored Products flow (ADR-097)

```mermaid
flowchart LR
  Admin[Workspace administrator] -->|XLSX and confirmed lists| Sheets[Bounded workspace-sheets reader]
  Sheets -->|Headers and lists only| Template[Account template version]
  Sheets -->|Names, IDs, state only| Index[Account entity index]
  Draft[Account draft batch] --> Validate[Validation]
  Template --> Validate
  Index --> Validate
  Gate[Existing listing gate and stored audits] --> Validate
  Keywords[Existing local keyword screening] --> Validate
  Policy[Account naming, limits and permissions] --> Validate
  Validate -->|No FIX findings| Writer[Fresh XLSX writer]
  Writer --> Log[Immutable exported batch and counts log]
  Writer --> Person[Person uploads in Ads console]
  Person -->|Downloaded XLSX result| Results[Alias reader and unique row matching]
  Results --> Attached[Batch result errors]
```

Listing Guard has no connection to the Ads console; both file transfers are performed by a person.
