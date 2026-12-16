import { useMemo, useRef, useState } from 'react';
import { Check, Minus, Plus, Save, Send, Trash2 } from 'lucide-react';
import api from '../../services/api';
import { usePermissions } from '../../hooks/usePermissions';
import { errorMessage, fieldErrorsFrom, getFormOrder, parseFormOrderDetail } from './api';
import { evaluateProductForm, matches } from './productFormRules';
import { estimateLine, estimateRatesFrom } from './reportCardEstimate';
import { OrderAssetField } from './OrderAssetField';
import { TrophyCatalogue } from './trophies/TrophyCatalogue';
import { trophyReferencePrice } from './trophies/catalogue';
import { savedLineSelections, selectionCodes, type AssetKind, type FormDefinition, type FormInput, type FormLine, type FormOrderDetail, type ProductGroup, type ProductOption } from './types';
import { awardsErrors, medalCount, sourceNeeded } from './awardsRules';
import { WorkbookImport } from './WorkbookImport';
import './product-form.css';

interface Props {
  categoryCode?: string; definition: FormDefinition; schoolId?: number | null;
  initialOrder?: FormOrderDetail; preview?: boolean; onSaved?: (detail: FormOrderDetail, placed: boolean) => void;
}

const renderOf = (group: ProductGroup) => group.render || (group.inputType && group.inputType !== 'SELECT' ? 'FIELD' : 'SELECT');
const activeOptions = (group: ProductGroup) => group.options.filter((o) => o.active).sort((a, b) => a.sortOrder - b.sortOrder);
const firstOption = (group: ProductGroup) => activeOptions(group).find((o) => o.specStatus === 'CONFIRMED')?.code || '';

export function ProductFormBuilder({ categoryCode, definition: suppliedDefinition, schoolId, initialOrder, preview = false, onSaved }: Props) {
  const { can } = usePermissions();
  const [saved, setSaved] = useState(initialOrder);
  const savedRef = useRef(initialOrder);
  const inFlight = useRef(false);
  const definition = saved?.formDefinition || suppliedDefinition;
  // The definition names its own category, so an order is never filed under another one.
  const orderCategory = categoryCode || definition.category.code;
  const groups = definition.groups.filter((g) => g.active).sort((a, b) => a.level - b.level);
  const awards = definition.category.productionProfile === 'AWARDS_V1';
  const medals = awards && definition.category.code === 'MEDALS';
  const orderGroups = groups.filter((g) => g.scope === 'ORDER');
  const lineGroups = groups.filter((g) => g.scope === 'LINE');
  // The prototypes split into two shapes: a table whose rows are one group's options, each with its
  // own quantity (notebook rulings, belt lengths), or a builder that adds one line at a time.
  const matrixGroup = medals ? undefined : lineGroups.find((g) => renderOf(g) === 'MATRIX');
  const contextGroups = lineGroups.filter((g) => g !== matrixGroup);
  const billBook = definition.category.code === 'BILLBOOKS';
  const customNumbers = [
    { selection: 'SLIPS_PER_PAGE', field: 'SLIPS_PER_PAGE_CUSTOM', description: 'custom slips per page' },
    { selection: 'PAGES', field: 'PAGES_CUSTOM', description: 'custom pages per book' },
  ];
  // Current definitions append companions; each belongs beside the choice it explains.
  if (billBook) for (const { selection, field } of customNumbers) {
    const companion = contextGroups.find(group => group.code === field);
    if (companion && contextGroups.some(group => group.code === selection)) {
      contextGroups.splice(contextGroups.indexOf(companion), 1);
      contextGroups.splice(contextGroups.findIndex(group => group.code === selection) + 1, 0, companion);
    }
  }
  // Notebooks count books and printed pages; every other category counts units and has no pages.
  const paged = definition.category.paged !== false;
  const trophies = definition.category.code === 'TROPHIES';
  const trophyOptions = lineGroups.find((group) => group.code === 'VARIANT')?.options || [];
  // The prototypes call this Quantity on the notebook form and Count everywhere else.
  const countLabel = paged ? 'Quantity' : 'Count';
  const defaultPageCount = paged ? 196 : 1;
  const applicableGroup = (group: ProductGroup, selections: Record<string, string>) => {
    const companion = billBook ? customNumbers.find(item => item.field === group.code) : undefined;
    if (medals && /_STICKER_ONLY$/.test(group.code)) return Number(selections[group.code.replace('_STICKER_ONLY', '_QTY')]) > 0;
    return !companion || selections[companion.selection] === 'CUSTOM';
  };
  const cleanSelections = (selections: Record<string, string>) => {
    const result = { ...selections };
    if (billBook) for (const { selection, field } of customNumbers) if (result[selection] !== 'CUSTOM') delete result[field];
    return result;
  };
  const customValueError = (selections: Record<string, string>) => {
    if (!billBook) return null;
    for (const { selection, field, description } of customNumbers) {
      if (selections[selection] !== 'CUSTOM') continue;
      const value = Number(selections[field]);
      if (!Number.isInteger(value) || value <= 0 || value > 2147483647)
        return { field, message: `Enter a positive whole number of ${description} (up to 2147483647).` };
    }
    return null;
  };

  const [input, setInput] = useState<FormInput>(() => initialOrder ? {
    orderSelections: selectionCodes(initialOrder.orderSelections),
    // Typed values (length, GSM, text) are stored on the line's attributes, apart from its option codes.
    lines: initialOrder.lines.map((line) => ({ lineKey: line.lineKey || crypto.randomUUID(), selections: cleanSelections(savedLineSelections(line)), bookCount: line.requestedBookCount ?? line.bookCount, pageCount: line.requestedPageCount ?? line.pageCount })),
  } : {
    orderSelections: Object.fromEntries(orderGroups.map((g) => [g.code, !awards && renderOf(g) === 'SEGMENTED' ? firstOption(g) : ''])),
    lines: [],
  });
  // What the builder at the top is currently set to, before anything is added to the order.
  const [context, setContext] = useState<Record<string, string>>(() =>
    Object.fromEntries(contextGroups.map((g) => [g.code, !awards && renderOf(g) === 'SEGMENTED' ? firstOption(g) : ''])));
  const [draftCount, setDraftCount] = useState('');
  const [matrixQty, setMatrixQty] = useState<Record<string, string>>({});
  const [matrixPages, setMatrixPages] = useState<Record<string, string>>({});
  const [requiredByDate, setRequiredByDate] = useState(initialOrder?.order.requiredByDate || '');
  const [notes, setNotes] = useState(initialOrder?.order.notes || '');
  const [files, setFiles] = useState<Partial<Record<AssetKind, File>>>({});
  // Print references accumulate rather than replacing one another.
  const [referenceFiles, setReferenceFiles] = useState<File[]>([]);
  const [lineFiles, setLineFiles] = useState<Record<string, File[] | undefined>>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [notice, setNotice] = useState('');
  const [saving, setSaving] = useState(false);

  const evaluation = useMemo(() => evaluateProductForm(definition.rules, input), [definition.rules, input]);
  const customized = input.orderSelections.CUSTOMIZATION === 'CUSTOMIZED';
  // The tracker runs a notebook order's delivery, so a notebook form never asks the school for a before-delivery asset,
  // whatever a draft saved before that change still carries in its snapshot (the server refuses the upload too).
  const assetRules = definition.rules.filter((r) => r.active !== false && r.ruleType === 'REQUIRE_ASSET'
    && !(definition.category.code === 'NOTEBOOKS' && r.params.stage === 'BEFORE_DELIVERY')
    && input.lines.some((line) => matches(r.matchOptions, { ...line.selections, ...input.orderSelections })));
  // Every prototype also offers an optional upload, and bill books and fliers take several print
  // references. An offer is dropped when the same kind is already required, so a customised
  // notebook shows one design field rather than two.
  const offerRules = definition.rules.filter((r) => r.active !== false && r.ruleType === 'OFFER_ASSET'
    && !assetRules.some((required) => required.params.assetKind === r.params.assetKind)
    && matches(r.matchOptions, input.orderSelections));
  const referenceRule = offerRules.find((r) => r.params.assetKind === 'PRINT_REFERENCE');
  const singleOffers = offerRules.filter((r) => r !== referenceRule);
  const artworkRule = [...assetRules, ...offerRules].find(rule => rule.params.assetKind === 'DESIGN');
  const lineArtwork = !!artworkRule || !definition.rules.some(rule => rule.ruleType === 'OFFER_ASSET' && rule.params.assetKind === 'DESIGN');
  const ruleAccept = (rule: { params: Record<string, string | number> }) => rule.params.accept ? String(rule.params.accept) : undefined;
  const ruleMaxBytes = (rule: { params: Record<string, string | number> }) => Number(rule.params.maxBytes) || undefined;
  const currentAsset = (kind: AssetKind) => saved?.assets.find((a) => a.assetKind === kind && !a.supersededAt && !a.lineKey);
  const canSave = preview || (saved ? can('order:update') : can('order:create'));
  const isPlaced = !!saved && saved.order.status !== 'DRAFT';
  const recordSaved = (detail: FormOrderDetail) => { savedRef.current = detail; setSaved(detail); };
  const totalUnits = input.lines.reduce((sum, line) => sum + (line.bookCount || 0), 0);

  const labelFor = (groupCode: string, optionCode: string) =>
    groups.find((g) => g.code === groupCode)?.options.find((o) => o.code === optionCode)?.label || optionCode;
  // What a line is called in the order list: its matrix option if there is one, otherwise the
  // selections that distinguish it.
  const lineLabel = (line: FormLine) => matrixGroup
    ? labelFor(matrixGroup.code, line.selections[matrixGroup.code])
    : contextGroups.map((g) => renderOf(g) === 'FIELD'
      ? line.selections[g.code] ? `${line.selections[g.code]}${g.unit ? ` ${g.unit}` : ''}` : ''
      : labelFor(g.code, line.selections[g.code])).filter(Boolean).join(' · ');
  // The server names a refused line by its index; the order list is where that line is, so say which one it is.
  const describeError = (key: string) => {
    const index = /^lines\[(\d+)\]\./.exec(key)?.[1];
    const line = index === undefined ? undefined : input.lines[Number(index)];
    return line ? `Sub Item ${Number(index) + 1} (${lineLabel(line)}): ` : '';
  };
  // Lines added together under the same context are shown as one block, as the prototypes do.
  const contextLabel = (line: FormLine) => contextGroups
    .map((g) => renderOf(g) === 'FIELD' ? '' : labelFor(g.code, line.selections[g.code]))
    .filter(Boolean).join(' · ');
  const blocks = useMemo(() => {
    const byContext = new Map<string, { label: string; lines: { line: FormLine; index: number }[] }>();
    input.lines.forEach((line, index) => {
      const key = contextGroups.map((g) => line.selections[g.code] || '').join('|');
      if (!byContext.has(key)) byContext.set(key, { label: contextLabel(line), lines: [] });
      byContext.get(key)!.lines.push({ line, index });
    });
    return [...byContext.values()];
  }, [input.lines]);

  const setLineCount = (index: number, value: number) => setInput((current) => ({
    ...current, lines: current.lines.map((item, i) => i === index ? { ...item, bookCount: Math.max(0, value) } : item),
  }));
  const removeLine = (index: number) => setInput((current) => ({ ...current, lines: current.lines.filter((_, i) => i !== index) }));

  const addMatrixRows = () => {
    const customError = customValueError(context);
    if (customError) { setErrors({ context: customError.message }); return; }
    const missing = contextGroups.find((g) => g.required && applicableGroup(g, context) && !context[g.code]);
    if (missing) { setErrors({ context: `Select ${missing.label.toLowerCase()}.` }); return; }
    const additions: FormLine[] = activeOptions(matrixGroup!)
      .filter((option) => Number(matrixQty[option.code]) > 0)
      .map((option) => ({
        lineKey: crypto.randomUUID(), selections: { ...cleanSelections(context), [matrixGroup!.code]: option.code },
        bookCount: Number(matrixQty[option.code]),
        pageCount: Number(matrixPages[option.code]) || defaultPageCount,
      }));
    if (!additions.length) { setErrors({ context: `Enter a ${countLabel.toLowerCase()} on at least one row.` }); return; }
    setErrors({});
    setInput((current) => {
      const lines = [...current.lines];
      for (const addition of additions) {
        const existing = lines.findIndex((line) => contextGroups.every((g) => line.selections[g.code] === addition.selections[g.code])
          && line.selections[matrixGroup!.code] === addition.selections[matrixGroup!.code]);
        if (existing >= 0) lines[existing] = { ...lines[existing], bookCount: lines[existing].bookCount + addition.bookCount, pageCount: addition.pageCount };
        else lines.push(addition);
      }
      return { ...current, lines };
    });
    setMatrixQty({});
  };

  const addSingleLine = () => {
    const customError = customValueError(context);
    if (customError) { setErrors({ context: customError.message }); return; }
    const missing = contextGroups.find((g) => g.required && applicableGroup(g, context) && !context[g.code]);
    if (missing) { setErrors({ context: `Enter ${missing.label.toLowerCase()}.` }); return; }
    const count = medals ? medalCount(context) : Number(draftCount);
    if (!count || !Number.isInteger(count) || count < 0 || count > 2147483647) { setErrors({ context: `Enter a ${countLabel.toLowerCase()}.` }); return; }
    setErrors({});
    setInput((current) => ({ ...current, lines: [...current.lines, { lineKey: crypto.randomUUID(), selections: cleanSelections(context), bookCount: count!, pageCount: defaultPageCount }] }));
    setDraftCount('');
  };

  const addTrophy = (variant: string, quantity: number) => {
    if (saving || isPlaced) return false;
    if (awards) {
      const missing = contextGroups.find(g => g.code !== 'VARIANT' && g.required && !context[g.code]?.trim());
      if (missing) { setErrors({ context: `Enter ${missing.label.toLowerCase()}.` }); return false; }
      if (input.lines.length >= 500) { setErrors({ lines: 'An order supports up to 500 Sub Items.' }); return false; }
      setInput(current => ({ ...current, lines: [...current.lines, { lineKey: crypto.randomUUID(), selections: { ...context, VARIANT: variant }, bookCount: quantity, pageCount: 1 }] }));
      setErrors({}); return true;
    }
    const currentLine = input.lines.find((line) => line.selections.VARIANT === variant);
    if ((!currentLine && input.lines.length >= 500) || (currentLine && currentLine.bookCount + quantity > 2147483647)) {
      setErrors({ lines: 'The order exceeds the supported line or quantity limit.' }); return false;
    }
    setInput((current) => {
      const existing = current.lines.findIndex((line) => line.selections.VARIANT === variant);
      if (existing >= 0) return { ...current, lines: current.lines.map((line, index) => index === existing
        ? { ...line, bookCount: line.bookCount + quantity } : line) };
      return { ...current, lines: [...current.lines, { lineKey: crypto.randomUUID(), selections: { VARIANT: variant }, bookCount: quantity, pageCount: 1 }] };
    });
    setErrors({});
    return true;
  };

  const save = async (place: boolean) => {
    if (preview || inFlight.current) return;
    const validation = { ...evaluation.fieldErrors, ...(awards ? awardsErrors(orderCategory, input) : {}) };
    if ((Object.values(files).some(Boolean) || Object.values(lineFiles).some(files => !!files?.length) || referenceFiles.length) && !can('order:update')) validation.assets = 'You do not have permission to upload attachments.';
    if (!input.lines.length) validation.lines = 'Add at least one line to the order.';
    input.lines.forEach((line, index) => {
      const customError = customValueError(line.selections);
      if (customError) validation[`lines[${index}].${customError.field}`] = customError.message;
    });
    for (const group of orderGroups.filter((g) => g.required && (!awards || sourceNeeded(g.code, input)))) {
      if (!input.orderSelections[group.code]) {
        const action = renderOf(group) === 'FIELD' ? 'Enter' : 'Select';
        validation[`orderSelections.${group.code}`] = `${action} ${group.label.toLowerCase()}.`;
      }
    }
    if (place) {
      if (evaluation.quantityResults.some((r) => !r.valid)) validation.quantity = 'The combined book count must match the required total before placing.';
      for (const rule of assetRules.filter((r) => r.params.stage === 'ON_PLACE')) {
        const kind = rule.params.assetKind as AssetKind;
        if (!files[kind] && !currentAsset(kind) && !(kind === 'DESIGN' && (Object.values(lineFiles).some(files => !!files?.length) || saved?.assets.some(asset => asset.assetKind === 'DESIGN' && !!asset.lineKey && !asset.supersededAt)))) validation[kind] = 'Attach design artwork before placing this order.';
      }
    }
    setErrors(validation); setNotice('');
    if (Object.keys(validation).length) return;
    setSaving(true); inFlight.current = true;
    try {
      const body = { orderData: { ...input, orderSelections: Object.fromEntries(Object.entries(input.orderSelections).filter(([key]) => !awards || sourceNeeded(key, input))), lines: input.lines.map((line) => ({ ...line, selections: cleanSelections(line.selections) })) }, requiredByDate: requiredByDate || null, notes };
      let detail: FormOrderDetail;
      if (savedRef.current) {
        detail = parseFormOrderDetail((await api.patch<unknown>(`/supply/orders/${savedRef.current.order.id}`, { ...body, version: savedRef.current.version })).data);
      } else {
        const created = (await api.post('/catalog/orders', { ...body, category: orderCategory, status: 'DRAFT', ...(schoolId ? { schoolId } : {}) })).data;
        if (!created || typeof created.id !== 'string') throw new Error('The saved order could not be read. Check your orders before retrying.');
        // Keep the id even if the subsequent detail request fails; retry must never create twice.
        const retained = { order: { id: created.id }, version: created.version, formDefinition: definition, assets: [], ...created } as FormOrderDetail;
        savedRef.current = retained;
        detail = await getFormOrder(created.id);
      }
      recordSaved(detail);
      const queued: [string, File, string?][] = [
        ...Object.entries(files).filter((entry): entry is [string, File] => !!entry[1]),
        ...referenceFiles.map((file) => ['PRINT_REFERENCE', file] as [string, File]),
        ...input.lines.flatMap(line => line.lineKey ? (lineFiles[line.lineKey] || []).map(file => ['DESIGN', file, line.lineKey] as [string, File, string]) : []),
      ];
      for (const [kind, file, lineKey] of queued) {
        const form = new FormData(); form.append('file', file); form.append('assetKind', kind);
        if (lineKey) form.append('lineKey', lineKey);
        await api.post(lineKey ? `/supply/orders/${detail.order.id}/lines/${lineKey}/design` : `/supply/orders/${detail.order.id}/assets`, form);
        if (lineKey) setLineFiles(current => ({ ...current, [lineKey]: current[lineKey]?.filter(pending => pending !== file).length ? current[lineKey]?.filter(pending => pending !== file) : undefined }));
        else if (kind === 'PRINT_REFERENCE') setReferenceFiles(current => current.filter(pending => pending !== file));
        else setFiles(current => ({ ...current, [kind]: current[kind as AssetKind] === file ? undefined : current[kind as AssetKind] }));
        detail = await getFormOrder(detail.order.id); recordSaved(detail);
      }
      if (queued.length) { setFiles({}); setReferenceFiles([]); setLineFiles({}); }
      if (place) { await api.post(`/catalog/orders/${detail.order.id}/place`); detail = await getFormOrder(detail.order.id); recordSaved(detail); }
      setNotice(place ? definition.category.code === 'NOTEBOOKS' ? 'Order placed. Our team will start work on it shortly.' : customized ? 'Order placed. Design approval and pricing are pending.' : 'Order placed. Processing and pricing are pending; no design approval is required.' : `Draft ${detail.order.id} saved.`);
      onSaved?.(detail, place);
    } catch (error) {
      // A form refusal carries its reason both as the message and on the field; show it once, on the field.
      const fieldErrors = fieldErrorsFrom(error);
      const message = errorMessage(error);
      const repeated = Object.values(fieldErrors).includes(message) || message === Object.values(fieldErrors).join(' ');
      setErrors({ ...fieldErrors, ...(repeated ? {} : { _api: message }) });
      if (savedRef.current?.order.id) {
        try { recordSaved(await getFormOrder(savedRef.current.order.id)); } catch { /* Retain the known draft id for retry. */ }
      }
    } finally { setSaving(false); inFlight.current = false; }
  };

  const optionDisabled = (option: ProductOption, selections: Record<string, string>) => option.specStatus === 'PENDING_SPEC'
    || definition.dependencies.some((dependency) => !dependency.allowed && dependency.childOptionId === option.id
      && groups.some((parent) => parent.options.some((o) => o.id === dependency.parentOptionId && selections[parent.code] === o.code)));

  // A group is presented the way its own prototype presents it: buttons, a dropdown or a typed entry.
  const groupControl = (group: ProductGroup, value: string, change: (value: string) => void, selections: Record<string, string>) => {
    const mode = renderOf(group);
    if (mode === 'FIELD') {
      const numeric = group.inputType === 'INTEGER' || group.inputType === 'DECIMAL';
      const externalLink = group.code.endsWith('_LINK') || group.code.endsWith('_URL');
      return <span className="ck-product-typed-field">
        <input aria-label={group.label} type={numeric ? 'number' : externalLink ? 'url' : 'text'}
          {...(numeric ? { min: group.inputType === 'INTEGER' ? '1' : '0.01', step: group.inputType === 'INTEGER' ? '1' : '0.01' } : externalLink ? { maxLength: 2048, placeholder: 'https://…' } : { maxLength: 120 })}
          value={value || ''} disabled={saving} onChange={(e) => change(e.target.value)} />
        {group.unit ? <span className="ck-product-unit">{group.unit}</span> : null}
      </span>;
    }
    if (mode === 'SEGMENTED') {
      return <span className="ck-product-seg" role="group" aria-label={group.label}>
        {activeOptions(group).map((option) => <button key={option.code} type="button"
          className={`ck-product-seg-btn${value === option.code ? ' is-on' : ''}`}
          aria-pressed={value === option.code} disabled={saving || optionDisabled(option, selections)}
          onClick={() => change(option.code)}>{option.label}</button>)}
      </span>;
    }
    return <select aria-label={group.label} value={value || ''} onChange={(e) => change(e.target.value)} disabled={saving}>
      <option value="">Select {group.label.toLowerCase()}</option>
      {activeOptions(group).map((option) => <option key={option.code} value={option.code} disabled={optionDisabled(option, selections)}>
        {option.label}{option.specStatus === 'PENDING_SPEC' ? ' - Specification pending from Custoking' : option.specText ? ` - ${option.specText}` : ''}
      </option>)}
    </select>;
  };

  // A <label> takes its first labelable descendant, so wrapping a row of buttons in one folds the
  // group's name into every button's accessible name. Segmented groups carry their own aria-label.
  const groupField = (group: ProductGroup, value: string, change: (value: string) => void, selections: Record<string, string>) => {
    const control = groupControl(group, value, change, selections);
    if (renderOf(group) === 'SEGMENTED') {
      return <div className="field" key={group.code}><span>{group.label}</span>{control}</div>;
    }
    return <label className="field" key={group.code}><span>{group.label}</span>{control}</label>;
  };

  // Report cards use rule-based estimates; trophies use the reviewed supplier catalogue.
  // Both are advisory and never submitted as customer-owned prices.
  const estimateRates = estimateRatesFrom(definition.rules);
  const trophyEstimate = trophies && !awards && input.lines.length ? input.lines.reduce((total, line) =>
    total + (trophyReferencePrice(line.selections.VARIANT) || 0) * line.bookCount, 0) : null;
  const missingTrophyPrices = trophies && input.lines.some((line) => trophyReferencePrice(line.selections.VARIANT) === null);
  const estimate = trophyEstimate ?? (estimateRates && input.lines.length ? input.lines.reduce((total, line) => {
    const pages = Number(labelFor('INNER_PAGES', line.selections.INNER_PAGES)) || 0;
    return total + estimateLine(estimateRates, {
      size: labelFor('SIZE', line.selections.SIZE),
      pages,
      folding: line.selections.FOLDING === 'YES',
      quantity: line.bookCount || 0,
    }).lineTotal;
  }, 0) : null);

  const builderSelections = { ...context, ...input.orderSelections };
  return <div className="ck-product-form">
    <div className="ck-product-section-head"><h2>{definition.category.label} order</h2>{definition.category.code !== 'NOTEBOOKS' && <span className="ck-status sam">Pending pricing</span>}</div>
    {notice && <div className="ck-alert ck-alert-g" role="status"><Check size={17} aria-hidden="true" />{notice}</div>}
    {!!Object.keys(errors).length && <div className="ck-alert ck-alert-re" role="alert"><div>{Object.entries(errors).map(([key, value]) => {
      const line = describeError(key);
      return <div key={key}>{line && <span>{line}</span>}{value}</div>;
    })}</div></div>}

    <fieldset className="ck-product-fieldset" disabled={saving || isPlaced}>
      <div className="ck-product-fields">
        {orderGroups.filter(group => !awards || sourceNeeded(group.code, input)).map((group) => groupField(group, input.orderSelections[group.code],
          (value) => setInput((current) => ({ ...current, orderSelections: { ...current.orderSelections, [group.code]: value } })), builderSelections))}
        {(!trophies || awards) && contextGroups.filter((group) => (!trophies || group.code !== 'VARIANT') && applicableGroup(group, context)).map((group) => groupField(group, context[group.code],
          (value) => setContext((current) => cleanSelections({ ...current, [group.code]: value })), builderSelections))}
        {!trophies && !medals && !matrixGroup && <label className="field"><span>{countLabel}</span>
          <input aria-label={countLabel} type="number" min="1" step="1" value={draftCount} onChange={(e) => setDraftCount(e.target.value)} />
        </label>}
        <label className="field"><span>Required by date</span><input type="date" value={requiredByDate} onChange={(e) => setRequiredByDate(e.target.value)} /></label>
      </div>

      {/* The prototypes keep the upload inside the choices card, above the line builder: a school
          attaches the artwork while it is choosing, not after the order has been assembled. */}
      {awards && !preview && !isPlaced && <WorkbookImport category={orderCategory} definition={definition} schoolId={schoolId} orderId={saved?.order.id} disabled={saving} onConfirm={(imported, images) => {
        if (input.lines.length + imported.lines.length > 500 || imported.lines.some(line => input.lines.some(existing => existing.lineKey === line.lineKey))) { setErrors({ import: 'Imported Sub Items exceed the 500-row limit or repeat a current Sub Item. Start a fresh preview.' }); return false; }
        setInput(current => ({ orderSelections: { ...current.orderSelections, ...imported.orderSelections }, lines: [...current.lines, ...imported.lines] }));
        setLineFiles(current => ({ ...current, ...images })); setErrors({});
      }} />}
      <div className="ck-product-assets">{assetRules.map((rule) => <OrderAssetField assetKind={rule.params.assetKind as AssetKind} key={rule.id ?? String(rule.params.assetKind)}
        label={rule.params.assetKind === 'DESIGN' ? 'Design artwork' : 'Pre-delivery photo'}
        requirement={rule.params.stage === 'ON_PLACE' ? 'Required to place order' : 'Required before delivery'}
        orderId={saved?.order.id} asset={currentAsset(rule.params.assetKind as AssetKind)} file={files[rule.params.assetKind as AssetKind]}
        disabled={saving || isPlaced || !can('order:update')} onFile={(file) => setFiles((current) => ({ ...current, [String(rule.params.assetKind)]: file }))} />)}

      {singleOffers.map((rule) => <OrderAssetField key={rule.id ?? `offer-${rule.params.assetKind}`}
        assetKind={rule.params.assetKind as AssetKind} label={String(rule.params.label || 'Attachment')} requirement="Optional"
        accept={ruleAccept(rule)} maxBytes={ruleMaxBytes(rule)}
        orderId={saved?.order.id} asset={currentAsset(rule.params.assetKind as AssetKind)} file={files[rule.params.assetKind as AssetKind]}
        disabled={saving || isPlaced || !can('order:update')} onFile={(file) => setFiles((current) => ({ ...current, [String(rule.params.assetKind)]: file }))} />)}

      {referenceRule && <div className="ck-product-references">
        {/* Several images may be shared for one order, so each new choice is added to the list. */}
        {[...(saved?.assets.filter((a) => a.assetKind === 'PRINT_REFERENCE' && !a.supersededAt) || []).map((asset, i) => ({ key: `saved-${asset.id}`, asset, file: undefined, index: i })),
          ...referenceFiles.map((file, i) => ({ key: `new-${i}`, asset: undefined, file, index: i }))].map((entry) => <OrderAssetField
            key={entry.key} assetKind="PRINT_REFERENCE" label={String(referenceRule.params.label || 'Print reference')} requirement="Optional"
            accept={ruleAccept(referenceRule)} maxBytes={ruleMaxBytes(referenceRule)}
            orderId={saved?.order.id} asset={entry.asset} file={entry.file}
            disabled={saving || isPlaced || !can('order:update')}
            onFile={entry.file ? (file) => setReferenceFiles((current) => current.filter((_, i) => file ? true : i !== entry.index)) : undefined} />)}
        <label className={`ck-btn ck-btn-ghost${saving || isPlaced ? ' ck-product-disabled' : ''}`} htmlFor="print-reference-add">Add an image</label>
        <input id="print-reference-add" className="ck-product-file-input" type="file" multiple
          accept={ruleAccept(referenceRule)} disabled={saving || isPlaced || !can('order:update')}
          aria-label={String(referenceRule.message || 'Share all the images')}
          onChange={(event) => {
            const chosen = [...(event.target.files || [])]; event.target.value = '';
            if (chosen.length) setReferenceFiles((current) => [...current, ...chosen]);
          }} />
        <p className="ck-product-muted">{String(referenceRule.message || '')}</p>
      </div>}</div>

      {trophies ? <TrophyCatalogue options={trophyOptions} disabled={saving || isPlaced}
        referenceOnly={awards && context.STICKER_ONLY !== 'NO'} onAdd={addTrophy} /> : matrixGroup ? <div className="ck-product-matrix">
        <table className="ck-product-matrix-table">
          <thead><tr><th>{matrixGroup.label}</th><th>{countLabel}</th>{paged && <th>Pages</th>}</tr></thead>
          <tbody>{activeOptions(matrixGroup).map((option) => <tr key={option.code}>
            <th scope="row">{option.label}</th>
            <td><input aria-label={`${countLabel} for ${option.label}`} type="number" min="0" step="1"
              value={matrixQty[option.code] || ''} onChange={(e) => setMatrixQty((current) => ({ ...current, [option.code]: e.target.value }))} /></td>
            {paged && <td><input aria-label={`Pages for ${option.label}`} type="number" min="1" step="1"
              value={matrixPages[option.code] ?? String(defaultPageCount)} onChange={(e) => setMatrixPages((current) => ({ ...current, [option.code]: e.target.value }))} /></td>}
          </tr>)}</tbody>
        </table>
        <div className="ck-product-matrix-foot">
          <span className="ck-product-muted">Rows left at 0 are skipped.</span>
          <button type="button" className="ck-btn ck-btn-ghost" onClick={addMatrixRows}><Plus size={16} aria-hidden="true" />Add to order</button>
        </div>
      </div> : <div className="ck-product-matrix-foot">
        <button type="button" className="ck-btn ck-btn-ghost" onClick={addSingleLine}><Plus size={16} aria-hidden="true" />Add</button>
      </div>}

      <section className="ck-product-order" role="region" aria-label="Order">
        <h3>Order</h3>
        {!input.lines.length && <p className="ck-product-muted">Nothing added yet.</p>}
        {blocks.map((block, blockIndex) => <div className="ck-product-order-block" key={blockIndex}>
          {block.label && <div className="ck-product-order-context">{block.label}</div>}
          <ul className="ck-product-order-lines">
            {block.lines.map(({ line, index }) => <li key={line.lineKey || index}>
              <span className="ck-product-order-name"><span className="ck-product-sub-item">Sub Item {index + 1}</span><span>{lineLabel(line)}</span></span>
              {!medals && <button type="button" className="ck-btn ck-btn-ghost ck-product-icon" aria-label={`Decrease ${lineLabel(line)}`}
                onClick={() => setLineCount(index, (line.bookCount || 0) - 1)}><Minus size={15} /></button>}
              {/* Distinct from the builder's own entry above, which carries the same option name. */}
              <input aria-label={`Ordered ${countLabel.toLowerCase()} for ${lineLabel(line)}`} type="number" min="0" step="1"
                disabled={medals} value={line.bookCount || 0} onChange={(e) => setLineCount(index, Number(e.target.value))} />
              {!medals && <button type="button" className="ck-btn ck-btn-ghost ck-product-icon" aria-label={`Increase ${lineLabel(line)}`}
                onClick={() => setLineCount(index, (line.bookCount || 0) + 1)}><Plus size={15} /></button>}
              {paged && <span className="ck-product-order-pages">{line.pageCount} pages</span>}
              {evaluation.lines[index] && evaluation.lines[index].bookCount !== line.bookCount
                && <span className="ck-product-adjustment">Raised to {evaluation.lines[index].bookCount.toLocaleString('en-IN')}</span>}
              {paged && evaluation.lines[index] && evaluation.lines[index].pageCount !== line.pageCount
                && <span className="ck-product-adjustment">Rounded from {line.pageCount} to {evaluation.lines[index].pageCount}</span>}
              <button type="button" className="ck-btn ck-btn-ghost ck-product-icon" aria-label={`Remove ${lineLabel(line)}`}
                onClick={() => removeLine(index)}><Trash2 size={15} /></button>
            {awards && <div className="ck-product-fields ck-award-line-fields">{lineGroups.filter(group => group.code !== 'VARIANT' && applicableGroup(group, line.selections)).map(group => groupField({ ...group, label: `Sub Item ${index + 1} ${group.label}` }, line.selections[group.code], value => setInput(current => ({ ...current, lines: current.lines.map((old, i) => { if (i !== index) return old; const selections = { ...old.selections, [group.code]: value }; return { ...old, selections, bookCount: medals ? medalCount(selections) ?? 0 : old.bookCount }; }) })), { ...input.orderSelections, ...line.selections }))}</div>}
            </li>)}
          </ul>
        </div>)}
      </section>

      {lineArtwork && input.lines.length > 0 && <section className="ck-product-line-designs" aria-label="Sub Item designs">
        <div className="ck-product-design-heading"><h3>Upload designs</h3>
          <p className="ck-product-muted">Add artwork for each Sub Item before placing the order. Uploaded designs appear in the order workflow.</p></div>
        {input.lines.map((line, index) => <div key={line.lineKey || index}><OrderAssetField key={line.lineKey || index} assetKind="DESIGN" label={`Sub Item ${index + 1} design`} requirement="Optional"
          accept={artworkRule ? ruleAccept(artworkRule) : 'image/png,image/jpeg,image/webp,application/pdf'} maxBytes={artworkRule ? ruleMaxBytes(artworkRule) : 5 * 1024 * 1024}
          orderId={saved?.order.id} asset={saved?.assets.find(asset => !!line.lineKey && asset.lineKey === line.lineKey && !asset.supersededAt)}
          file={line.lineKey ? lineFiles[line.lineKey]?.[0] : undefined} disabled={saving || isPlaced || !can('order:update') || !line.lineKey}
          onFile={file => { if (line.lineKey) setLineFiles(current => ({ ...current, [line.lineKey!]: file ? [file] : undefined })); }} />
          {(line.lineKey ? lineFiles[line.lineKey]?.slice(1) : [])?.map((file,i) => <p key={`${file.name}:${i}`}>{file.name} ? Sub Item {index+1}<button type="button" className="ck-btn ck-btn-ghost" disabled={saving||isPlaced} onClick={()=>setLineFiles(current=>({...current,[line.lineKey!]:current[line.lineKey!]?.filter(pending=>pending!==file)}))}>Remove imported image {i+2}</button></p>)}
        </div>)}
      </section>}

      {evaluation.quantityResults.map((result, index) => <div key={index} className={`ck-product-quantity ${result.valid ? 'ck-product-quantity-complete' : ''}`} role="status">
        <div><strong>All sizes combined</strong><span>{result.actualTotal.toLocaleString('en-IN')} / {result.requiredTotal.toLocaleString('en-IN')} books</span></div>
        <span>{result.valid ? 'Required total met' : result.difference > 0 ? `${result.difference.toLocaleString('en-IN')} more books needed` : `${Math.abs(result.difference).toLocaleString('en-IN')} books over the required total`}</span>
      </div>)}

      {definition.category.notesEnabled && <label className="field"><span>Notes</span>
        <textarea rows={2} value={notes} maxLength={255} onChange={(e) => setNotes(e.target.value)} /></label>}
      {!customized && !awards && <p className="ck-product-muted">No design approval required</p>}
    </fieldset>

    {estimate !== null && <div className="ck-product-estimate" role="status">
      <span><strong>{missingTrophyPrices ? 'Priced items estimate' : 'Estimated total'}</strong> {estimate.toLocaleString('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 })}</span>
      <span className="ck-product-muted">{missingTrophyPrices ? 'Some items require a quote. ' : ''}Estimate only. The Custoking quote is the price of record.</span>
    </div>}
    {!preview && !isPlaced && <div className="ck-product-footbar">
      <span className="ck-product-foot-summary">{totalUnits.toLocaleString('en-IN')} {paged ? 'books' : 'units'}{saved?.order.id ? ` · Draft ${saved.order.id}` : ''}</span>
      <span className="ck-product-foot-actions">
        <button type="button" className="ck-btn ck-btn-ghost" disabled={saving || !canSave} onClick={() => void save(false)}><Save size={16} aria-hidden="true" />{saving ? 'Saving...' : 'Save draft'}</button>
        <button type="button" className="ck-btn ck-btn-g" disabled={saving || !canSave || !can('order:create')} onClick={() => void save(true)}><Send size={16} aria-hidden="true" />Place order</button>
      </span>
    </div>}
  </div>;
}
