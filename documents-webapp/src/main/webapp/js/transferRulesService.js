// Time during which a request and its answer are shared with new reads, counted from the sending of the request:
// short enough to see a change of the rules in an open page
const TRANSFER_RULES_SHARING_DURATION = 10000;
let sharedTransferRules = null;

export function getTransfertRulesDownloadDocumentStatus() {
  return getSharedTransferRules().then(data => {
    if (data) {
      return data.downloadDocumentStatus !== 'true';
    }
  });
}

export function getDocumentsTransferRules() {
  return getSharedTransferRules().then(data => data && {...data});
}

function getSharedTransferRules() {
  if (!sharedTransferRules || performance.now() >= sharedTransferRules.expirationTime) {
    const entry = {
      promise: fetchTransferRules(),
      expirationTime: performance.now() + TRANSFER_RULES_SHARING_DURATION,
    };
    const drop = () => sharedTransferRules === entry && (sharedTransferRules = null);
    entry.promise.catch(drop);
    sharedTransferRules = entry;
  }
  return sharedTransferRules.promise;
}

function fetchTransferRules() {
  return fetch(`${eXo.env.portal.context}/${eXo.env.portal.rest}/transferRules/getTransfertRulesDocumentStatus`, {
    method: 'GET',
    credentials: 'include',
  }).then(resp => {
    if (!resp || !resp.ok) {
      throw new Error('Response code indicates a server error');
    } else {
      return resp.json();
    }
  });
}
