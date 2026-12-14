import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../services/api';
import { ProductFormBuilder } from './ProductFormBuilder';
import { billBookDetailDefinition, flexDefinition, notebookDefinition, reportCardDefinition, savedBillBook, savedFlex, savedNotebook, tieDefinition } from './catalogTestFixtures';
vi.mock('../../services/api', () => ({ default: { post: vi.fn(), patch: vi.fn(), get: vi.fn() } }));
vi.mock('../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: () => true }) }));
beforeEach(() => { vi.clearAllMocks(); URL.createObjectURL = vi.fn(() => 'blob:artwork'); URL.revokeObjectURL = vi.fn(); });
afterEach(cleanup);
describe('ProductFormBuilder in the prototype format', () => {
  // The notebook prototype picks Category and Size once, then shows every ruling as a row with its
  // own quantity, and "Add to order" moves the non-zero rows into the order.
  it('picks context once and adds the non-zero matrix rows as lines', () => {
    render(<ProductFormBuilder definition={notebookDefinition} schoolId={7} preview />);
    // A SEGMENTED group is a row of buttons, not a dropdown.
    expect(screen.getByRole('button', { name: 'Custom' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Wholesale' })).toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: 'Category' })).not.toBeInTheDocument();
    // A SELECT group stays a dropdown.
    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    // The MATRIX group is one row per option, all fifteen of them.
    expect(screen.getAllByRole('spinbutton', { name: /Quantity for / })).toHaveLength(15);

    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '1000' } });
    fireEvent.change(screen.getByLabelText('Quantity for Ruling 1'), { target: { value: '400' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));

    // Two rows had a quantity; the other thirteen are skipped.
    const order = screen.getByRole('region', { name: 'Order' });
    expect(within(order).getAllByRole('listitem')).toHaveLength(2);
    expect(within(order).getByText('Single rule')).toBeInTheDocument();
    expect(within(order).queryByText('Ruling 2')).not.toBeInTheDocument();
  });

  it('steps a line quantity up and down and removes it', () => {
    render(<ProductFormBuilder definition={notebookDefinition} schoolId={7} preview />);
    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '10' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    const order = screen.getByRole('region', { name: 'Order' });
    fireEvent.click(within(order).getByRole('button', { name: 'Increase Single rule' }));
    expect(within(order).getByLabelText('Ordered quantity for Single rule')).toHaveValue(11);
    fireEvent.click(within(order).getByRole('button', { name: 'Decrease Single rule' }));
    expect(within(order).getByLabelText('Ordered quantity for Single rule')).toHaveValue(10);
    fireEvent.click(within(order).getByRole('button', { name: 'Remove Single rule' }));
    expect(within(order).queryByRole('listitem')).not.toBeInTheDocument();
  });

  // Flex has no matrix: the prototype builds one line at a time from typed measurements.
  it('adds a single line from typed fields when there is no matrix group', () => {
    render(<ProductFormBuilder definition={flexDefinition} schoolId={7} preview />);
    expect(screen.getByRole('button', { name: 'Star flex' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add to order' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Star flex' }));
    fireEvent.change(screen.getByLabelText('Length'), { target: { value: '6' } });
    fireEvent.change(screen.getByLabelText('Breadth'), { target: { value: '3' } });
    fireEvent.change(screen.getByLabelText('Count'), { target: { value: '4' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));
    const order = screen.getByRole('region', { name: 'Order' });
    expect(within(order).getAllByRole('listitem')).toHaveLength(1);
    expect(within(order).getByRole('listitem')).toHaveTextContent('Star flex');
  });
});

describe('ProductFormBuilder, 2026-09-25 product decisions', () => {
  it('renders Bill Books typed copy, color and optional design-link fields', () => {
    render(<ProductFormBuilder definition={billBookDetailDefinition} preview />);
    expect(screen.getByLabelText('Page copies needed')).toHaveAttribute('type', 'number');
    expect(screen.getByLabelText('Color of first page')).toHaveAttribute('type', 'text');
    expect(screen.getByLabelText('Design file link (optional)')).toHaveAttribute('type', 'url');
  });

  // A wholesale notebook run is printed from stock, so there is no artwork to attach. The upload
  // belongs to the customised choice only.
  it('offers the sample design for a customised notebook and not for a wholesale one', () => {
    render(<ProductFormBuilder definition={notebookDefinition} preview />);
    // Custom is the first confirmed option, so the upload is there on arrival.
    expect(screen.getByRole('heading', { name: 'Sample design' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Wholesale' }));
    expect(screen.queryByRole('heading', { name: 'Sample design' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Custom' }));
    expect(screen.getByRole('heading', { name: 'Sample design' })).toBeInTheDocument();
  });

  // Report cards are the only category that shows a school a price, and it is computed, not typed.
  it('shows a computed estimate and offers no way to type a price', () => {
    render(<ProductFormBuilder definition={reportCardDefinition} preview />);
    expect(screen.queryByText(/Estimated total/)).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'A4' }));
    fireEvent.click(screen.getByRole('button', { name: '8' }));
    fireEvent.click(screen.getByRole('button', { name: 'Yes' }));
    fireEvent.change(screen.getByLabelText('Count'), { target: { value: '100' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));

    // (16*100) + (14*100*2) + 900 = 5300, with D9 excluded.
    expect(screen.getByText(/Estimated total/)).toBeInTheDocument();
    expect(screen.getByText(/5,300/)).toBeInTheDocument();
    expect(screen.getByText(/the Custoking quote is the price of record/i)).toBeInTheDocument();
    // No price entry anywhere on the school's form.
    expect(screen.queryByLabelText(/price|cost/i)).not.toBeInTheDocument();
  });

  // Ties have no order-scope group: the segmented choice is per line, above the length matrix.
  it('drives a line-scoped segmented choice into the matrix rows', () => {
    render(<ProductFormBuilder definition={tieDefinition} preview />);
    expect(screen.getByRole('group', { name: 'Tie type' })).toBeInTheDocument();
    expect(screen.getAllByRole('spinbutton', { name: /Count for / })).toHaveLength(6);
    // No page column on a category that counts units.
    expect(screen.queryByLabelText(/Pages for/)).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Cloth Tie' }));
    fireEvent.change(screen.getByLabelText('Count for Long Tie'), { target: { value: '12' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    const order = screen.getByRole('region', { name: 'Order' });
    expect(within(order).getAllByRole('listitem')).toHaveLength(1);
    expect(within(order).getByText('Long Tie')).toBeInTheDocument();
    expect(within(order).getByText('Cloth Tie')).toBeInTheDocument();
  });

  it('shows the note on a category that collects one and nowhere else', () => {
    const { unmount } = render(<ProductFormBuilder definition={notebookDefinition} preview />);
    expect(screen.queryByLabelText('Notes')).not.toBeInTheDocument();
    unmount();
    render(<ProductFormBuilder definition={{ ...flexDefinition, category: { ...flexDefinition.category, notesEnabled: true } }} preview />);
    expect(screen.getByLabelText('Notes')).toBeInTheDocument();
  });

  it('places a customised order with no artwork attached', async () => {
    // The design upload stays, but it no longer blocks placement.
    const withoutArtworkRule = {
      ...notebookDefinition,
      rules: notebookDefinition.rules.filter((rule) => !(rule.ruleType === 'REQUIRE_ASSET' && rule.params.assetKind === 'DESIGN')),
    };
    const detail = savedNotebook('PROCESSING');
    vi.mocked(api.post).mockImplementation(async (url) => {
      if (url === '/catalog/orders') return { data: { id: 'ORD-42', formVersion: 2, version: 0 } };
      return { data: {} };
    });
    vi.mocked(api.get).mockResolvedValue({ data: detail });
    vi.mocked(api.patch).mockResolvedValue({ data: detail });
    render(<ProductFormBuilder definition={withoutArtworkRule} schoolId={7} />);
    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '1000' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    fireEvent.click(screen.getByRole('button', { name: 'Place order' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/catalog/orders/ORD-42/place'));
    expect(screen.queryByText('Attach design artwork before placing this order.')).not.toBeInTheDocument();
  });
});

describe('ProductFormBuilder notebook photo rule', () => {
  it('shows no before-delivery asset requirement on a notebook form, even if an old draft snapshot carries the rule', () => {
    expect(notebookDefinition.rules.some((r) => r.ruleType === 'REQUIRE_ASSET' && r.params.stage === 'BEFORE_DELIVERY')).toBe(true);
    render(<ProductFormBuilder definition={notebookDefinition} schoolId={7} preview />);
    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '10' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    expect(screen.queryByText('Pre-delivery photo')).not.toBeInTheDocument();
    expect(screen.queryByText('Required before delivery')).not.toBeInTheDocument();
  });
});

describe('ProductFormBuilder', () => {
  it('renders typed entries with their unit and no page column for a non-paged category', () => {
    render(<ProductFormBuilder categoryCode="FLEX" definition={flexDefinition} preview />);
    const length = screen.getByLabelText('Length');
    expect(length).toHaveAttribute('type', 'number');
    expect(screen.getAllByText('ft').length).toBeGreaterThan(0);
    // A short choice is a row of buttons, as the flex prototype shows.
    expect(screen.getByRole('group', { name: 'Type of flex' })).toBeInTheDocument();
    // Flex has no page concept, so no page entry appears anywhere.
    expect(screen.queryByLabelText(/pages/i)).not.toBeInTheDocument();
    fireEvent.change(length, { target: { value: '6.5' } });
    expect(length).toHaveValue(6.5);
  });

  it('disables sizes with no agreed spec, snaps pages and aggregates every added line', () => {
    render(<ProductFormBuilder definition={notebookDefinition} preview />);
    expect(screen.getByRole('option', { name: 'King - Specification pending from Custoking' })).toBeDisabled();
    expect(screen.getByRole('option', { name: 'Drawing book - Specification pending from Custoking' })).toBeDisabled();
    expect(screen.getAllByRole('option', { name: 'FA / A4 notebook' })).toHaveLength(1);

    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '400' } });
    fireEvent.change(screen.getByLabelText('Pages for Single rule'), { target: { value: '198' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    // The requested page count is kept and the snapped one is shown beside it.
    expect(screen.getByText('Rounded from 198 to 196')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'JUMBO_LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '600' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    expect(screen.getAllByText('All sizes combined')).toHaveLength(1);
    expect(screen.getByText('Required total met')).toBeInTheDocument();
    expect(screen.queryByText('Pending pricing')).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/price|GST/i)).not.toBeInTheDocument();
  });

  it('files the order under its own category rather than defaulting to notebooks', async () => {
    vi.mocked(api.post).mockImplementation(async (url) => {
      if (url === '/catalog/orders') return { data: { id: 'ORD-9', formVersion: 1, version: 0 } };
      return { data: {} };
    });
    vi.mocked(api.get).mockImplementation(async () => ({ data: savedNotebook('DRAFT', false) }));
    vi.mocked(api.patch).mockImplementation(async () => ({ data: savedNotebook('DRAFT', false) }));
    const definition = { ...flexDefinition, groups: [...flexDefinition.groups, {
      id: 14, categoryCode: 'FLEX', code: 'DESIGN_FILE_LINK', label: 'Design file link (optional)',
      render: 'FIELD' as const, scope: 'ORDER' as const, level: 90, required: false, active: true,
      selectionType: 'SINGLE', inputType: 'TEXT' as const, unit: '', options: [],
    }] };
    // No categoryCode prop: the definition already names the category, and defaulting to
    // NOTEBOOKS filed every flex, flier, bill book and belt order as a notebook order.
    render(<ProductFormBuilder definition={definition} schoolId={7} />);
    fireEvent.change(screen.getByLabelText('Design file link (optional)'), { target: { value: 'https://drive.google.com/file/d/artwork' } });
    fireEvent.click(screen.getByRole('button', { name: 'Star flex' }));
    fireEvent.change(screen.getByLabelText('Length'), { target: { value: '6' } });
    fireEvent.change(screen.getByLabelText('Breadth'), { target: { value: '3' } });
    fireEvent.change(screen.getByLabelText('Count'), { target: { value: '4' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));
    fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/catalog/orders', expect.objectContaining({
      category: 'FLEX',
      orderData: expect.objectContaining({
        orderSelections: { DESIGN_FILE_LINK: 'https://drive.google.com/file/d/artwork' },
      }),
    })));
  });

  it('saves an incomplete aggregate as draft and retries placement using that same id', async () => {
    let detail = savedNotebook('DRAFT', false);
    let places = 0;
    vi.mocked(api.get).mockImplementation(async () => ({ data: detail }));
    vi.mocked(api.patch).mockImplementation(async () => ({ data: detail }));
    vi.mocked(api.post).mockImplementation(async (url) => {
      if (url === '/catalog/orders') return { data: { id: 'ORD-42', formVersion: 2, version: 0 } };
      if (String(url).endsWith('/place')) { places++; if (places === 1) throw new Error('Temporary failure'); detail = savedNotebook('PROCESSING', false); }
      return { data: {} };
    });
    render(<ProductFormBuilder definition={notebookDefinition} schoolId={7} />);
    fireEvent.click(screen.getByRole('button', { name: 'Wholesale' }));
    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '37' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    fireEvent.click(screen.getByRole('button', { name: 'Place order' }));
    expect(await screen.findByText('Temporary failure')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Place order' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: 'Place order' }));
    expect(await screen.findByText('Order placed. Our team will start work on it shortly.')).toBeInTheDocument();
    expect(vi.mocked(api.post).mock.calls.filter(([url]) => url === '/catalog/orders')).toHaveLength(1);
    expect(api.patch).toHaveBeenCalledWith('/supply/orders/ORD-42', expect.objectContaining({ version: 0 }));
    expect(vi.mocked(api.post).mock.calls[0][1]).toEqual(expect.objectContaining({ schoolId: 7, status: 'DRAFT', orderData: expect.objectContaining({ orderSelections: { CUSTOMIZATION: 'NON_CUSTOMIZED' } }) }));
    expect(vi.mocked(api.post).mock.calls[0][1]).not.toHaveProperty('totalAmount');
  });

  it('allows a customized draft without artwork or a complete total, and reopens requested selections', async () => {
    const detail = savedNotebook();
    vi.mocked(api.post).mockResolvedValue({ data: { id: detail.order.id, version: 0 } });
    vi.mocked(api.get).mockResolvedValue({ data: detail });
    const view = render(<ProductFormBuilder definition={notebookDefinition} />);
    fireEvent.change(screen.getByLabelText('Size'), { target: { value: 'LONG' } });
    fireEvent.change(screen.getByLabelText('Quantity for Single rule'), { target: { value: '400' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add to order' }));
    fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(await screen.findByText('Draft ORD-42 saved.')).toBeInTheDocument();
    expect(api.post).toHaveBeenCalledTimes(1);
    // Reopening a saved draft shows what was requested, not what the rules adjusted it to.
    view.unmount(); render(<ProductFormBuilder definition={notebookDefinition} initialOrder={detail} />);
    expect(screen.getByText('Rounded from 198 to 196')).toBeInTheDocument();
    expect(screen.getByLabelText('Ordered quantity for Single rule')).toHaveValue(1000);
    fireEvent.click(screen.getByRole('button', { name: 'Place order' }));
    expect(await screen.findByText('Attach design artwork before placing this order.')).toBeInTheDocument();
  });
});

// A typed measurement is stored on the line's `attributes`, apart from its option codes. Reopening a
// draft used to rebuild each line from the option codes alone, so the order list read
// "Star flex · ft · ft" and Save draft sent the line without its measurements (CK-1018).
describe('ProductFormBuilder reopening a draft with typed line values', () => {
  it.each([['Bill books', savedBillBook], ['Notebooks', savedNotebook]] as const)('offers stable Sub Item design uploads for %s', async (_name, makeDetail) => {
    const detail = makeDetail(); const key = '11111111-1111-4111-8111-111111111111';
    detail.lines[0].lineKey = key;
    detail.formDefinition = { ...detail.formDefinition, rules: [...detail.formDefinition.rules, { categoryCode: detail.formDefinition.category.code, ruleType: 'OFFER_ASSET', params: { assetKind: 'DESIGN', accept: 'image/png,image/jpeg,application/pdf', maxBytes: 5242880 }, priority: 50, message: 'Sample design', matchOptions: {}, active: true }] };
    vi.mocked(api.patch).mockResolvedValue({ data: detail }); vi.mocked(api.get).mockResolvedValue({ data: detail }); vi.mocked(api.post).mockResolvedValue({ data: { id: 1 } });
    render(<ProductFormBuilder definition={detail.formDefinition} initialOrder={detail} />);
    const design = screen.getByRole('region', { name: 'Sub Item 1 design' });
    const image = new File(['design'], 'item-design.png', { type: 'image/png' });
    fireEvent.change(within(design).getByLabelText('Choose file'), { target: { files: [image] } });
    fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith(`/supply/orders/${detail.order.id}/lines/${key}/design`, expect.any(FormData)));
    expect((vi.mocked(api.post).mock.calls[0][1] as FormData).get('file')).toBe(image);
  });
  it.each(['Save draft','Place order'])('%s uploads both Sub Item designs against their own stable identities',async action=>{
    const detail=savedFlex();const first='11111111-1111-4111-8111-111111111111',second='22222222-2222-4222-8222-222222222222';
    detail.lines[0].lineKey=first;detail.lines.push({...detail.lines[0],id:202,lineNo:2,lineKey:second,attributes:{LENGTH_FT:3,BREADTH_FT:2},bookCount:11,requestedBookCount:11});
    vi.mocked(api.patch).mockResolvedValue({data:detail});vi.mocked(api.get).mockResolvedValue({data:detail});vi.mocked(api.post).mockResolvedValue({data:{id:1}});
    render(<ProductFormBuilder definition={flexDefinition} initialOrder={detail}/>);
    const order=screen.getByRole('region',{name:/^Order$/});
    expect(within(order).getByText('Sub Item 1')).toBeInTheDocument();expect(within(order).getByText('Sub Item 2')).toBeInTheDocument();
    const one=new File(['first'],'line-one.png',{type:'image/png'}),two=new File(['second'],'line-two.png',{type:'image/png'});
    fireEvent.change(within(screen.getByRole('region',{name:'Sub Item 1 design'})).getByLabelText('Choose file'),{target:{files:[one]}});
    fireEvent.change(within(screen.getByRole('region',{name:'Sub Item 2 design'})).getByLabelText('Choose file'),{target:{files:[two]}});
    fireEvent.click(screen.getByRole('button',{name:action}));
    await waitFor(()=>expect(api.post).toHaveBeenCalledTimes(action==='Place order'?3:2));
    expect(vi.mocked(api.post).mock.calls.filter(([path])=>String(path).endsWith('/design')).map(([path,body])=>[path,(body as FormData).get('file')])).toEqual([
      [`/supply/orders/CK-1018/lines/${first}/design`,one],[`/supply/orders/CK-1018/lines/${second}/design`,two],
    ]);
    if(action==='Place order')expect(vi.mocked(api.post).mock.calls[2][0]).toBe('/catalog/orders/CK-1018/place');
    expect((vi.mocked(api.patch).mock.calls[0][1] as {orderData:{lines:{lineKey:string}[]}}).orderData.lines.map(line=>line.lineKey)).toEqual([first,second]);
  });
  it('shows the saved measurements and saves them back unchanged', async () => {
    const detail = savedFlex();
    vi.mocked(api.patch).mockResolvedValue({ data: detail });
    vi.mocked(api.get).mockResolvedValue({ data: detail });
    render(<ProductFormBuilder definition={flexDefinition} initialOrder={detail} />);

    const order = screen.getByRole('region', { name: 'Order' });
    expect(within(order).getByRole('listitem')).toHaveTextContent('Star flex · 6 ft · 4.5 ft');
    expect(within(order).getByLabelText('Ordered count for Star flex · 6 ft · 4.5 ft')).toHaveValue(4);

    fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.patch).toHaveBeenCalledTimes(1));
    expect(api.patch).toHaveBeenCalledWith('/supply/orders/CK-1018', {
      orderData: { orderSelections: {}, lines: [{ lineKey: expect.any(String), selections: { FLEX_TYPE: 'STAR', LENGTH_FT: '6', BREADTH_FT: '4.5' }, bookCount: 4, pageCount: 1 }] },
      requiredByDate: null, notes: '', version: 2,
    });
  });

  it('keeps whole-number and text values on a reopened bill book line', async () => {
    const detail = savedBillBook();
    vi.mocked(api.patch).mockResolvedValue({ data: detail });
    vi.mocked(api.get).mockResolvedValue({ data: detail });
    render(<ProductFormBuilder definition={billBookDetailDefinition} initialOrder={detail} />);

    expect(within(screen.getByRole('region', { name: 'Order' })).getByRole('listitem')).toHaveTextContent('A4 · 2 · Pink');
    fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.patch).toHaveBeenCalledTimes(1));
    expect(vi.mocked(api.patch).mock.calls[0][1]).toEqual(expect.objectContaining({
      orderData: {
        orderSelections: { DESIGN_FILE_LINK: 'https://drive.google.com/file/d/bill' },
        lines: [{ lineKey: expect.any(String), selections: { SIZE: 'A4', PAGE_COPIES: '2', COLOR_FIRST_PAGE: 'Pink' }, bookCount: 10, pageCount: 1 }],
      },
    }));
  });
});

// The server answers a refused save or placement with {message} and, for a form error, the field it
// belongs to. The form has to show that reason, once, and say which line it is about.
describe('ProductFormBuilder showing a refusal from the server', () => {
  const refusal = (data: unknown) => Object.assign(new Error('Request failed with status code 400'), { response: { status: 400, data } });

  it('names the line a field error belongs to and does not repeat the message', async () => {
    const detail = savedFlex();
    vi.mocked(api.patch).mockResolvedValue({ data: detail });
    vi.mocked(api.get).mockResolvedValue({ data: detail });
    vi.mocked(api.post).mockRejectedValue(refusal({ message: 'Enter Length', fieldErrors: { 'lines[0].selections.LENGTH_FT': 'Enter Length' } }));
    render(<ProductFormBuilder definition={flexDefinition} initialOrder={detail} />);

    fireEvent.click(screen.getByRole('button', { name: 'Place order' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Sub Item 1 (Star flex · 6 ft · 4.5 ft): Enter Length');
    expect(within(alert).getAllByText('Enter Length')).toHaveLength(1);
    expect(alert).not.toHaveTextContent('Request failed with status code 400');
  });

  it('shows a refusal reason that carries no field', async () => {
    const detail = savedFlex();
    vi.mocked(api.patch).mockResolvedValue({ data: detail });
    vi.mocked(api.get).mockResolvedValue({ data: detail });
    vi.mocked(api.post).mockRejectedValue(refusal({ message: 'This action is unavailable while the order is PROCESSING' }));
    render(<ProductFormBuilder definition={flexDefinition} initialOrder={detail} />);

    fireEvent.click(screen.getByRole('button', { name: 'Place order' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('This action is unavailable while the order is PROCESSING');
    expect(alert).not.toHaveTextContent('Request failed with status code 400');
  });
});
