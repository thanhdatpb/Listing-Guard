import type { components } from './app-api';

export type Frame = components['schemas']['Frame'];
export type Messages = components['schemas']['Messages'];
export type Nav = components['schemas']['Nav'];
export type ListingIndex = components['schemas']['ListingIndexView'];
export type ListingIndexCause = components['schemas']['ListingIndexCause'];
export type ListingActionResult = components['schemas']['ListingActionResult'];
export type ListingRemoval = components['schemas']['ListingRemovalView'];
export type ListingPage = components['schemas']['ListingPage'];
export type ListingPageRow = components['schemas']['ListingPageRow'];
export type ListingPageColumn = components['schemas']['ListingPageColumn'];
export type ListingPreview = components['schemas']['ListingPreview'];
export type ListingFindings = components['schemas']['ListingFindings'];
export type ListingFinding = components['schemas']['ListingFinding'];
export type CopilotPanel = components['schemas']['CopilotPanel'];
export type CopilotSuggestion = components['schemas']['CopilotSuggestion'];
export type CopilotAnswer = components['schemas']['CopilotAnswer'];
export type ListingSaved = components['schemas']['ListingSaveAnswer'];
export type ListingChecked = components['schemas']['ListingCheckAnswer'];
export type ListingCheckedRow = components['schemas']['ListingCheckedRow'];
export type ListingConflictRow = components['schemas']['ListingConflictRow'];
export type ListingEditBody = components['schemas']['ListingEdit'];
export type ListingAnswer = components['schemas']['ListingAnswer'];
export type ListingOperated = components['schemas']['ListingOperationAnswer'];
export type ListingOperationBody = components['schemas']['ListingOperation'];
export type ListingCauses = components['schemas']['ListingCauses'];
export type ListingCause = components['schemas']['ListingCause'];
export type ListingCauseAction = components['schemas']['ListingCauseAction'];
export type ListingCausePlace = components['schemas']['ListingCausePlace'];
export type ListingCauseKeep = components['schemas']['ListingCauseKeep'];
export type ListingCustomize = components['schemas']['ListingCustomize'];
export type ListingCustomizeAnswer = components['schemas']['ListingCustomizeAnswer'];
export type ListingChildren = components['schemas']['ListingChildren'];
export type ListingChildrenBody = components['schemas']['ListingChildrenBody'];
export type ListingChildrenPlan = components['schemas']['ListingChildrenPlan'];
export type ListingChildrenAnswer = components['schemas']['ListingChildrenAnswer'];
export type ListingHistory = components['schemas']['ListingHistory'];
export type ListingHistoryChange = components['schemas']['ListingHistoryChange'];
export type ListingNew = components['schemas']['ListingNew'];
export type ListingNewField = components['schemas']['ListingNewField'];
export type ListingMade = components['schemas']['ListingMade'];
export type ListingCloneBody = components['schemas']['ListingCloneBody'];
export type ListingClonePreview = components['schemas']['ListingClonePreview'];
export type BulkFixForm = components['schemas']['BulkFixForm'];
export type BulkFixGroupImpact = components['schemas']['BulkFixGroupImpact'];
export type BulkFixPreview = components['schemas']['BulkFixPreview'];
export type BulkFixPreviewBody = components['schemas']['BulkFixPreviewBody'];
export type BulkFixStarted = components['schemas']['BulkFixStarted'];
export type BulkFixApplied = components['schemas']['BulkFixApplied'];
export type BulkFixImpact = components['schemas']['BulkFixImpact'];
export type BulkFixRuns = components['schemas']['BulkFixRuns'];
export type BulkFixRun = components['schemas']['BulkFixRun'];
export type ReviewPanel = components['schemas']['ReviewPanel'];
export type Design = components['schemas']['Design'];
export type DesignDetail = components['schemas']['DesignDetail'];
export type DesignAnswer = components['schemas']['DesignAnswer'];
export type DesignCheckList = components['schemas']['DesignCheckList'];
export type DesignCheckPage = components['schemas']['DesignCheckPage'];
export type DesignCheckAnswer = components['schemas']['DesignCheckAnswer'];
export type DesignCheckCandidates = components['schemas']['DesignCheckCandidates'];
export type DesignHandoff = components['schemas']['DesignHandoff'];
export type DesignKeep = components['schemas']['DesignKeep'];
export type DesignsGiven = components['schemas']['DesignsGiven'];
export type ListingImages = components['schemas']['ListingImages'];
export type ListingImageAnswer = components['schemas']['ListingImageAnswer'];
export type PictureObjects = components['schemas']['PictureObjects'];
export type PictureMark = components['schemas']['PictureMark'];
export type Takedowns = components['schemas']['Takedowns'];
export type TakenDownMatch = components['schemas']['TakenDownMatch'];
export type TakedownReport = components['schemas']['TakedownReport'];
export type UsptoCheck = components['schemas']['UsptoCheck'];
export type UsptoCheckAnswer = components['schemas']['UsptoCheckAnswer'];
export type TrademarkData = components['schemas']['TrademarkData'];
export type TrademarkMark = components['schemas']['TrademarkMark'];
export type TrademarkRow = components['schemas']['TrademarkRow'];
export type TrademarkReportResult = components['schemas']['TrademarkReportResult'];
export type QuickCheckListingContext = components['schemas']['QuickCheckListingContext'];
export type QuickCheckListingMapping = components['schemas']['QuickCheckListingMapping'];
export type QuickCheckListingScan = components['schemas']['QuickCheckListingScan'];
export type QuickCheckListingRow = components['schemas']['QuickCheckListingRow'];
export type QuickCheckListingPreview = components['schemas']['QuickCheckListingPreview'];
export type QuickCheckListingApplied = components['schemas']['QuickCheckListingApplied'];
export type ReauditForm = components['schemas']['ReauditForm'];
export type ReauditResult = components['schemas']['ReauditResult'];
export type ReauditRisk = components['schemas']['ReauditRisk'];
export type ReauditRun = components['schemas']['ReauditRun'];
export type CheckHistoryPage = components['schemas']['CheckHistoryPage'];
export type CheckHistoryResult = components['schemas']['CheckHistoryResult'];
export type KeywordColumns = components['schemas']['KeywordCheckColumns'];
export type KeywordContext = components['schemas']['KeywordCheckContext'];
export type KeywordResult = components['schemas']['KeywordCheckResult'];
export type KeywordLine = components['schemas']['KeywordCheckLine'];
export type SearchHit = components['schemas']['SearchHit'];
export type ImportStart = components['schemas']['ImportStart'];
export type ImportChoice = components['schemas']['ImportChoice'];
export type ImportStage = components['schemas']['ImportStage'];
export type ImportSheet = components['schemas']['ImportSheet'];
export type ImportMapping = components['schemas']['ImportMapping'];
export type ImportPlan = components['schemas']['ImportPlan'];
export type ImportDone = components['schemas']['ImportDone'];
export type ExportForm = components['schemas']['ExportForm'];
export type ExportChoice = components['schemas']['ExportChoice'];
export type ExportPlan = components['schemas']['ExportPlan'];
export type ExportPaste = components['schemas']['ExportPaste'];
export type ExportSetChoice = components['schemas']['ExportSetChoice'];
export type ExportSetPlan = components['schemas']['ExportSetPlan'];
export type ExportChanges = components['schemas']['ExportChanges'];
export type ExportDiff = components['schemas']['ExportDiff'];
export type ExportPosted = components['schemas']['ExportPosted'];
export type ExportPostedRow = components['schemas']['ExportPostedRow'];
export type ExportMarked = components['schemas']['ExportMarked'];
export type ReviewQueue = components['schemas']['ReviewQueue'];
export type ReviewLine = components['schemas']['ReviewLine'];
export type ReviewOption = components['schemas']['ReviewOption'];
export type ReviewSet = components['schemas']['ReviewSet'];
export type ReviewGridRow = components['schemas']['ReviewGridRow'];
export type ReviewCell = components['schemas']['ReviewCell'];
export type ReviewComment = components['schemas']['ReviewComment'];
export type ReviewDecision = components['schemas']['ReviewDecision'];
export type ReviewSaid = components['schemas']['ReviewSaid'];
export type ReviewNotices = components['schemas']['ReviewNotices'];
export type OverviewView = components['schemas']['OverviewView'];
export type OverviewFigure = components['schemas']['OverviewFigure'];
export type OverviewTable = components['schemas']['OverviewTable'];
export type OverviewChart = components['schemas']['OverviewChart'];
export type OverviewReport = components['schemas']['OverviewReport'];
export type OverviewReportSection = components['schemas']['OverviewReportSection'];
export type SettingsPage = components['schemas']['SettingsPage'];
export type SettingsTab = components['schemas']['SettingsTab'];
export type SettingsBlock = components['schemas']['SettingsBlock'];
export type SettingsForm = components['schemas']['SettingsForm'];
export type SettingsField = components['schemas']['SettingsField'];
export type SettingsDone = components['schemas']['SettingsDone'];

export class ApiError extends Error {
  /**
   * {@code code} is the stable word of the RFC 7807 problem (for example `too-many-phrases`) and {@code detail} its words for the reader; both are
   * empty when the answer had none.
   */
  constructor(readonly status: number, readonly code = '', readonly detail = '') {
    super(`HTTP ${status}`);
  }
}

export function loginAddress(location: Pick<Location, 'pathname' | 'search' | 'hash'>) {
  return '/?' + new URLSearchParams({ next: location.pathname + location.search + location.hash });
}

/** One call to {@code /app-api}: the session and the CSRF token go with it, and a refusal is an {@link ApiError}. */
export async function send(path: string, options: RequestInit = {}, csrf?: string): Promise<Response> {
  const method = options.method?.toUpperCase() ?? 'GET';
  const headers = new Headers(options.headers);
  headers.set('Accept', 'application/json, application/problem+json');
  if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(method)) {
    if (!csrf) throw new Error('Missing app CSRF token');
    headers.set('X-XSRF-TOKEN', csrf);
  }
  const response = await fetch('/app-api' + path, { ...options, credentials: 'same-origin', headers });
  if (response.status === 401) window.location.assign(loginAddress(window.location));
  if (!response.ok) {
    const problem: { code?: unknown; detail?: unknown } = await response.json().then(body => body as object, () => ({}));
    const text = (value: unknown) => (typeof value === 'string' ? value : '');
    throw new ApiError(response.status, text(problem.code), text(problem.detail));
  }
  return response;
}

export async function request<T>(path: string, options: RequestInit = {}, csrf?: string): Promise<T> {
  const response = await send(path, options, csrf);
  return response.status === 204 ? undefined as T : await response.json() as T;
}

export function translator(messages: Record<string, string>) {
  return (key: string) => {
    const value = messages[key];
    if (value !== undefined) return value;
    console.warn(`Missing app message: ${key}`);
    return key;
  };
}

export type Translate = ReturnType<typeof translator>;
export type KeywordDetail = components['schemas']['KeywordCheckDetail'];
export type KeywordPastPage = components['schemas']['KeywordCheckPastPage'];
