import { RequestQueue, Dataset, KeyValueStore } from 'crawlee';
const rq = await RequestQueue.open();
await rq.addRequests([{ url: 'https://example.com/a', userData: { label: 'LIST' } }, { url: 'https://example.com/b' }, { url: 'https://example.com/c', method: 'POST', payload: 'x=1', useExtendedUniqueKey: true }]);
await rq.addRequest({ url: 'https://example.com/front' }, { forefront: true });
await rq.addRequest({ url: 'https://example.com/front2' }, { forefront: true });
const r = await rq.fetchNextRequest();           // front2 (newest forefront first)
r.userData.seen = true;
await rq.markRequestAsHandled(r);
const r2 = await rq.fetchNextRequest();          // front
r2.retryCount = 2; r2.errorMessages = ['boom'];
await rq.reclaimRequest(r2);
const named = await RequestQueue.open('named-q');
await named.addRequest({ url: 'https://example.com/n1' });
const ds = await Dataset.open();
await ds.pushData([{ a: 1 }, { b: 'two', nested: { x: [1, 2] } }]);
const nds = await Dataset.open('named-ds');
await nds.pushData({ n: true });
const kv = await KeyValueStore.open();
await kv.setValue('STATE', { n: 1 });
await kv.setValue('blob', Buffer.from('hi'), { contentType: 'text/plain' });
await kv.setValue('INPUT', { startUrls: ['https://example.com'] });
console.log('done3');
