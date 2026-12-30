import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Pencil, Plus, Send } from 'lucide-react';
import { toast } from 'sonner';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Input, NativeSelect, Textarea } from '@/components/ui/input';
import { Field } from '@/components/ui/label';
import { PageHeader } from '@/components/common';
import { api, errorMessage } from '@/services/api';
import { useAuth } from '@/contexts/AuthContext';

interface Faq { id: number; question: string; answer: string; published: boolean }
interface SupportRequest { id: number; subject: string; status: string; createdAt: string }
interface AdminRequest extends SupportRequest { ownerName: string; description: string; updatedAt: string }
interface FaqDraft { id?: number; question: string; answer: string; published: boolean }
const statuses = ['OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED'];

export default function HelpSupportPage() {
  const { user } = useAuth();
  const isAdmin = user?.role === 'ADMIN';
  const [faqs, setFaqs] = useState<Faq[]>([]);
  const [requests, setRequests] = useState<SupportRequest[]>([]);
  const [adminRequests, setAdminRequests] = useState<AdminRequest[]>([]);
  const [allFaqs, setAllFaqs] = useState<Faq[]>([]);
  const [faqDraft, setFaqDraft] = useState<FaqDraft>({ question: '', answer: '', published: false });
  const [question, setQuestion] = useState('');
  const [answer, setAnswer] = useState('');
  const [faqFilter, setFaqFilter] = useState('');
  const [subject, setSubject] = useState('');
  const [description, setDescription] = useState('');
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [busy, setBusy] = useState(false);

  const visibleFaqs = useMemo(() => faqs.filter((faq) => !faqFilter
    || `${faq.question} ${faq.answer}`.toLowerCase().includes(faqFilter.toLowerCase())), [faqs, faqFilter]);

  const reload = async () => {
    setLoading(true);
    setLoadError('');
    try {
      const [faqResult, requestResult] = await Promise.all([
        api.get<Faq[]>('/helpdesk/faqs'),
        api.get<SupportRequest[]>('/helpdesk/requests/me'),
      ]);
      setFaqs(faqResult.data);
      setRequests(requestResult.data);
      if (isAdmin) {
        const [adminRequestResult, allFaqResult] = await Promise.all([
          api.get<AdminRequest[]>('/helpdesk/admin/requests'),
          api.get<Faq[]>('/helpdesk/admin/faqs'),
        ]);
        setAdminRequests(adminRequestResult.data);
        setAllFaqs(allFaqResult.data);
      }
    } catch (error) {
      setLoadError(errorMessage(error));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { void reload(); }, [isAdmin]);

  const ask = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    try {
      const result = await api.post<{ answer: string }>('/helpdesk/chat', { question });
      setAnswer(result.data.answer);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  };

  const submitRequest = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    try {
      await api.post('/helpdesk/requests', { subject, description });
      setSubject('');
      setDescription('');
      toast.success('Support request submitted');
      await reload();
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  };

  const saveFaq = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    try {
      if (faqDraft.id) await api.put(`/helpdesk/admin/faqs/${faqDraft.id}`, faqDraft);
      else await api.post('/helpdesk/admin/faqs', faqDraft);
      toast.success(faqDraft.published ? 'FAQ published' : 'FAQ saved as unpublished');
      setFaqDraft({ question: '', answer: '', published: false });
      await reload();
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  };

  const updateStatus = async (request: AdminRequest, status: string) => {
    try {
      await api.put(`/helpdesk/admin/requests/${request.id}`, { status });
      toast.success('Request status updated');
      await reload();
    } catch (error) {
      toast.error(errorMessage(error));
    }
  };

  return (
    <>
      <PageHeader title="Help & Support" description="Browse published FAQs or send a confidential support request to the administrator queue." />
      {loadError && <p role="alert" className="mb-4 rounded-xl border border-destructive/30 bg-destructive/5 p-3 text-sm text-destructive">{loadError}</p>}
      {loading && <p role="status" className="mb-4 text-sm text-muted-foreground">Loading support information…</p>}
      <div className="grid gap-4 xl:grid-cols-2">
        <Card>
          <CardHeader><CardTitle>Ask the portal assistant</CardTitle></CardHeader>
          <CardContent>
            <p className="mb-3 text-sm text-muted-foreground">Answers come only from published FAQs. The assistant does not search tickets or account records.</p>
            <form className="flex flex-col gap-2 sm:flex-row" onSubmit={ask}>
              <Input required maxLength={1000} value={question} onChange={(event) => setQuestion(event.target.value)} placeholder="How do I use the portal?" aria-label="Ask a question" />
              <Button loading={busy} type="submit"><Send /> Ask</Button>
            </form>
            {answer && <p aria-live="polite" className="mt-3 rounded-xl bg-muted p-3 text-sm">{answer}</p>}
          </CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>Frequently asked questions</CardTitle></CardHeader>
          <CardContent className="space-y-3">
            <Input value={faqFilter} onChange={(event) => setFaqFilter(event.target.value)} placeholder="Filter published FAQs" aria-label="Filter FAQs" />
            {visibleFaqs.length === 0 ? <p className="text-sm text-muted-foreground">No published FAQs match.</p> : visibleFaqs.map((faq) => (
              <details key={faq.id} className="rounded-xl border px-4 py-3">
                <summary className="cursor-pointer font-medium">{faq.question}</summary>
                <p className="mt-2 whitespace-pre-wrap text-sm text-muted-foreground">{faq.answer}</p>
              </details>
            ))}
          </CardContent>
        </Card>
      </div>

      <div className="mt-4 grid gap-4 xl:grid-cols-2">
        <Card>
          <CardHeader><CardTitle>Raise a support request</CardTitle></CardHeader>
          <CardContent>
            <form className="space-y-3" onSubmit={submitRequest}>
              <Field label="Subject" htmlFor="support-subject"><Input id="support-subject" required maxLength={200} value={subject} onChange={(event) => setSubject(event.target.value)} /></Field>
              <Field label="Description" htmlFor="support-description"><Textarea id="support-description" required maxLength={4000} rows={5} value={description} onChange={(event) => setDescription(event.target.value)} /></Field>
              <p className="text-xs text-muted-foreground">Your request is visible to you and authorized administrators. Do not include passwords or authentication codes.</p>
              <Button loading={busy} type="submit">Submit request</Button>
            </form>
          </CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>My support requests</CardTitle></CardHeader>
          <CardContent className="space-y-2">
            {requests.length === 0 ? <p className="text-sm text-muted-foreground">You have no support requests.</p> : requests.map((request) => (
              <div key={request.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-muted/50 px-3 py-2.5">
                <div><p className="font-medium">{request.subject}</p><p className="text-xs text-muted-foreground">#{request.id} · {new Date(request.createdAt).toLocaleString()}</p></div>
                <span className="rounded-full bg-background px-2.5 py-1 text-xs font-semibold">{request.status.replace('_', ' ')}</span>
              </div>
            ))}
          </CardContent>
        </Card>
      </div>

      {isAdmin && (
        <section className="mt-6 space-y-4" aria-label="Administrator helpdesk tools">
          <h2 className="font-display text-xl font-semibold">Administrator queue</h2>
          <Card>
            <CardHeader><CardTitle>Confidential support requests</CardTitle></CardHeader>
            <CardContent className="space-y-3">
              {adminRequests.length === 0 ? <p className="text-sm text-muted-foreground">No requests in the queue.</p> : adminRequests.map((request) => (
                <details key={request.id} className="rounded-xl border px-4 py-3">
                  <summary className="flex cursor-pointer flex-wrap items-center justify-between gap-2 font-medium">
                    <span>#{request.id} · {request.subject} · {request.ownerName}</span>
                    <span className="text-xs text-muted-foreground">{new Date(request.createdAt).toLocaleString()}</span>
                  </summary>
                  <p className="my-3 whitespace-pre-wrap text-sm">{request.description}</p>
                  <div className="flex flex-wrap items-center gap-2">
                    <NativeSelect aria-label={`Status for request ${request.id}`} className="w-44" value={request.status} onChange={(event) => void updateStatus(request, event.target.value)}>
                      {statuses.map((status) => <option key={status} value={status}>{status.replace('_', ' ')}</option>)}
                    </NativeSelect>
                  </div>
                </details>
              ))}
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>Manage FAQs</CardTitle></CardHeader>
            <CardContent className="grid gap-5 lg:grid-cols-2">
              <form className="space-y-3" onSubmit={saveFaq}>
                <Field label="Question" htmlFor="admin-faq-question"><Input id="admin-faq-question" required maxLength={300} value={faqDraft.question} onChange={(event) => setFaqDraft((old) => ({ ...old, question: event.target.value }))} /></Field>
                <Field label="Answer" htmlFor="admin-faq-answer"><Textarea id="admin-faq-answer" required maxLength={10000} rows={5} value={faqDraft.answer} onChange={(event) => setFaqDraft((old) => ({ ...old, answer: event.target.value }))} /></Field>
                <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={faqDraft.published} onChange={(event) => setFaqDraft((old) => ({ ...old, published: event.target.checked }))} /> Published</label>
                <div className="flex gap-2">
                  <Button loading={busy} type="submit">{faqDraft.id ? <Pencil /> : <Plus />}{faqDraft.id ? 'Save FAQ' : 'Add FAQ'}</Button>
                  {faqDraft.id && <Button variant="outline" type="button" onClick={() => setFaqDraft({ question: '', answer: '', published: false })}>Cancel edit</Button>}
                </div>
              </form>
              <div className="space-y-2">
                {allFaqs.map((faq) => (
                  <div key={faq.id} className="flex items-start justify-between gap-3 rounded-xl bg-muted/50 p-3">
                    <div><p className="font-medium">{faq.question}</p><p className="text-xs text-muted-foreground">{faq.published ? 'Published' : 'Unpublished'}</p></div>
                    <Button variant="outline" size="sm" onClick={() => setFaqDraft({ id: faq.id, question: faq.question, answer: faq.answer, published: faq.published })}><Pencil /> Edit</Button>
                  </div>
                ))}
              </div>
            </CardContent>
          </Card>
        </section>
      )}
    </>
  );
}
