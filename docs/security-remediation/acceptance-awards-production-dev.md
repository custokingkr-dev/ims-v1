# Medal, Trophy and Tie dev acceptance

Structured release and synthetic acceptance record. No credentials or real school/vendor data are included. Production remains held.

```json
{
  "schemaVersion": 1,
  "reviewedSourceCommit": "671a19a03aef7bc73624bf712c687e1dae2911b9",
  "productionHeld": true,
  "coreRelease": {
    "pr": 464,
    "ciRun": 49928413303,
    "cdRun": 49930092849,
    "commit": "09ebb328df7862356497c5fd640615e45c266134",
    "artifactId": 17061347700,
    "artifactDigest": "sha256:19231ac2a8fa378dd892b48f2e0bb335108d970f8675701c30db38282344eff7",
    "exactChangedServicesBound": [
      "api-gateway",
      "billing-service",
      "frontend",
      "identity-service",
      "operations-service",
      "platform-service",
      "school-core-service"
    ],
    "devReadyAt100Percent": 7,
    "productionImageRevisionTrafficUnchanged": 8,
    "signaturesApprovalsAndHealthBound": true,
    "inventoryObservedAt": "2026-12-16T23:42:38.665Z"
  },
  "previewRelease": {
    "pr": 465,
    "ciRun": 49932072675,
    "cdRun": 49934321574,
    "commit": "671a19a03aef7bc73624bf712c687e1dae2911b9",
    "artifactId": 17062792057,
    "artifactDigest": "sha256:1af15cdcf41e0a4847774ed930681dd186bece131335c734eefc675a9e983506",
    "exactChangedServicesBound": [
      "frontend",
      "operations-service"
    ],
    "devReadyAt100Percent": 7,
    "productionImageRevisionTrafficUnchanged": 8,
    "signaturesApprovalsAndHealthBound": true,
    "inventoryObservedAt": "2026-12-16T23:50:34.720Z"
  },
  "finalDevServices": [
    {
      "service": "api-gateway",
      "revision": "custoking-api-gateway-dev-00075-98c",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-api-gateway@sha256:8ae8ad68f2b7276ee178b881e9e103f6f5c8cfb20268dce1f5e7cea137b5f823",
      "trafficPercent": 100
    },
    {
      "service": "billing-service",
      "revision": "custoking-billing-service-dev-00048-qvx",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-billing-service@sha256:9793ce1f5ad34cbdbb40e8ebc8b2d39f231802cdeb9b37788ec7c7b3dce15030",
      "trafficPercent": 100
    },
    {
      "service": "frontend",
      "revision": "custoking-frontend-dev-00095-xch",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-frontend@sha256:f574f166f813520ca68e71dd68ecac7edb44067aa59af9a5fc3dc5146d5147cf",
      "trafficPercent": 100
    },
    {
      "service": "identity-service",
      "revision": "custoking-identity-service-dev-00054-74q",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service@sha256:442cb87014f79c53f806d642e63015d6a1a2cf79ee5cafcb66d5ac102efe3757",
      "trafficPercent": 100
    },
    {
      "service": "operations-service",
      "revision": "custoking-operations-service-dev-00063-rhg",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-operations-service@sha256:d1625e531d33e4fb82c6ea1a8e0de3d4cdfcf694eabc088fd2eb5bdada970f32",
      "trafficPercent": 100
    },
    {
      "service": "platform-service",
      "revision": "custoking-platform-service-dev-00065-b7c",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-platform-service@sha256:885d9e0e5fa8f0ee006fd972dead1f274b9698767713415a67bfbe600cb3a7d5",
      "trafficPercent": 100
    },
    {
      "service": "school-core-service",
      "revision": "custoking-school-core-service-dev-00113-kxq",
      "image": "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-school-core-service@sha256:4eccc0cdfdf3b706eef408ef96fa10765aed981a37583a48fa90d174a5ccac04",
      "trafficPercent": 100
    }
  ],
  "migrations": {
    "catalog": {
      "version": "47",
      "newMigrations": 1
    },
    "workflow": {
      "version": "40",
      "newMigrations": 1
    },
    "previewNewMigrations": 0
  },
  "hosted": {
    "orders": [
      {
        "id": "CK-1114",
        "category": "TROPHIES",
        "orderedCount": 2,
        "status": "COMPLETED",
        "version": 10,
        "tracks": [
          {
            "key": "STANDARD",
            "completed": 9,
            "total": 9
          }
        ],
        "estimatedCompletionDate": "2027-01-15"
      },
      {
        "id": "CK-1115",
        "category": "MEDALS",
        "orderedCount": 2,
        "status": "COMPLETED",
        "version": 9,
        "tracks": [
          {
            "key": "STANDARD",
            "completed": 9,
            "total": 9
          }
        ],
        "estimatedCompletionDate": "2027-01-15"
      },
      {
        "id": "CK-1116",
        "category": "TIES",
        "orderedCount": 3,
        "status": "COMPLETED",
        "version": 20,
        "tracks": [
          {
            "key": "READYMADE",
            "completed": 5,
            "total": 5
          },
          {
            "key": "COTTON",
            "completed": 7,
            "total": 7
          },
          {
            "key": "SATIN",
            "completed": 7,
            "total": 7
          }
        ],
        "estimatedCompletionDate": "2026-12-25"
      }
    ],
    "fivePathsCompleted": true,
    "canonicalOrders": 3,
    "scopeDenial404": true,
    "exactStageRetryStatuses": [
      200,
      200,
      409
    ],
    "incorrectHookQuantity400": true,
    "correctHookQuantity": 2,
    "designHistory": {
      "total": 4,
      "oneRetired": true,
      "originalHashRetained": true
    },
    "configuration": {
      "typedPreview": true,
      "protectedRemoval400": true,
      "effectiveProfilesUnchanged": true
    },
    "finalPreview": {
      "orders": [
        {
          "id": "CK-1114",
          "category": "TROPHIES",
          "tracks": 1,
          "status": "COMPLETED",
          "fullAfterTracks": true,
          "completedMigrationBlocked": true,
          "versionUnchanged": true
        },
        {
          "id": "CK-1115",
          "category": "MEDALS",
          "tracks": 1,
          "status": "COMPLETED",
          "fullAfterTracks": true,
          "completedMigrationBlocked": true,
          "versionUnchanged": true
        },
        {
          "id": "CK-1116",
          "category": "TIES",
          "tracks": 3,
          "status": "COMPLETED",
          "fullAfterTracks": true,
          "completedMigrationBlocked": true,
          "versionUnchanged": true
        }
      ],
      "allFiveTracksPreserved": true,
      "realFinalPdfs": 3,
      "scope": "Read-only owner preview of completed synthetic orders; changed-control migration is covered by real PostgreSQL and mocked UI tests."
    },
    "pdfs": [
      {
        "category": "TROPHIES",
        "pages": 1,
        "savedFieldsVerified": [
          "Synthetic first award",
          "Synthetic second award",
          "9256",
          "Only stickers"
        ],
        "imageDraws": 3,
        "originalLinks": 3,
        "sha256": "6eed17b73b3373046077fa7605f8dd67ff827ccb281bfb70599ea3b15abf7efc"
      },
      {
        "category": "MEDALS",
        "pages": 1,
        "savedFieldsVerified": [
          "Synthetic Medal",
          "Gold quantity",
          "Silver quantity",
          "Ribbon",
          "School",
          "Custoking"
        ],
        "imageDraws": 1,
        "originalLinks": 1,
        "sha256": "a14d4d0cd7a4dd2056b133b78d998875da19a0e123991d9fad34f12d51a036f7"
      },
      {
        "category": "TIES",
        "pages": 1,
        "savedFieldsVerified": [
          "Readymade",
          "Cloth Tie",
          "Satin Tie",
          "48 inch",
          "14 inch"
        ],
        "imageDraws": 3,
        "originalLinks": 3,
        "sha256": "d976f1df8af0728a384466b018c24cabd071238b013aab69754bc87ce928018d"
      }
    ],
    "cleanup": {
      "closedOwnedOrders": [
        "CK-1113",
        "CK-1114",
        "CK-1115",
        "CK-1116"
      ],
      "disabledTemporaryAccounts": [
        221,
        222,
        223,
        224,
        225,
        226
      ],
      "sessionsLoggedOut": true,
      "telegramSettingsAndDestinationsUnchanged": true
    },
    "fixtureCorrections": [
      "Identical PNG bytes were correctly deduplicated; distinct synthetic PNG fixtures were used for multiple-image/history verification.",
      "The Medal hook quantity of one was refused with400; explicit reconciliation supplied the correct per-order quantity of two and completed all remaining paths."
    ]
  },
  "verificationBoundaries": [
    "Hosted acceptance uses authenticated owner APIs and real exported PDFs. Desktop/mobile browser cases use mocked responses.",
    "Changed-control migration apply/proposal equality and immutability were verified with real local PostgreSQL; hosted checks read completed owned orders and verified migration refusal plus full afterTracks without writes.",
    "No new live Telegram rule, provider send, real school order, real vendor record or production deployment was performed.",
    "Synthetic orders/assets remain as attributable audit records; temporary accounts are disabled. Legacy orders without trusted production composition are not automatically migrated."
  ]
}
```
