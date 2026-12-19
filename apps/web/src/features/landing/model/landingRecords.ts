export const recordFilters = [
  { source: "all", label: "All" },
  { source: "city", label: "City" },
  { source: "university", label: "University" },
] as const;

export type LandingRecordFilter = (typeof recordFilters)[number]["source"];

export const landingRecords = [
  {
    title: "Neighborhood Climate Resilience Grant",
    organization: "City Office of Sustainability",
    deadline: "May 15, 2026",
    source: "city",
    host: "citygrants.gov",
  },
  {
    title: "Applied Urban Data Fellowship",
    organization: "Northstate School of Public Policy",
    deadline: "May 28, 2026",
    source: "university",
    host: "funding.northstate.edu",
  },
  {
    title: "Community Arts & Civic Spaces Fund",
    organization: "Department of Cultural Affairs",
    deadline: "Jun 10, 2026",
    source: "city",
    host: "citygrants.gov",
  },
  {
    title: "Open Science Infrastructure Seed Award",
    organization: "Northstate Office of Research",
    deadline: "Jun 22, 2026",
    source: "university",
    host: "funding.northstate.edu",
  },
  {
    title: "Small Business Digital Access Microgrant",
    organization: "City Economic Development Agency",
    deadline: "Jul 01, 2026",
    source: "city",
    host: "citygrants.gov",
  },
  {
    title: "Green Neighborhoods Fund",
    organization: "City Office of Sustainability",
    deadline: "Jul 15, 2026",
    source: "city",
    host: "citygrants.gov",
  },
  {
    title: "Public Health Research Award",
    organization: "Northstate School of Public Policy",
    deadline: "Aug 01, 2026",
    source: "university",
    host: "funding.northstate.edu",
  },
  {
    title: "Local Heritage Preservation Grant",
    organization: "Department of Cultural Affairs",
    deadline: "Aug 14, 2026",
    source: "city",
    host: "citygrants.gov",
  },
  {
    title: "Community Science Fellowship",
    organization: "Northstate Office of Research",
    deadline: "Sep 01, 2026",
    source: "university",
    host: "funding.northstate.edu",
  },
  {
    title: "Inclusive Business Innovation Fund",
    organization: "City Economic Development Agency",
    deadline: "Sep 15, 2026",
    source: "city",
    host: "citygrants.gov",
  },
] as const;

export function getPreviewRecords(filter: LandingRecordFilter) {
  const previewRecords = landingRecords.slice(0, 4);
  return filter === "all"
    ? previewRecords
    : previewRecords.filter((record) => record.source === filter);
}

export const landingApiResponse = `{
  "data": [{
    "record_id": 1,
    "source_id": "00000000-0000-4000-8000-000000000001",
    "title": ${JSON.stringify(landingRecords[0].title)},
    "organization": ${JSON.stringify(landingRecords[0].organization)},
    "deadline": "2026-05-15"
  }],
  "meta": {
    "schema_version": 1, "dataset_revision": 1,
    "returned_count": 1, "next_cursor": null, "has_more": false
  }
}`;
