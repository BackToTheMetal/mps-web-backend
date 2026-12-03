function fn() {
  var baseUrl = karate.properties['mps.server.baseUrl'] || 'http://127.0.0.1:8080';
  var repoId = karate.properties['mps.server.repoId'] || '';
  var mainHead = karate.properties['mps.server.mainHead'] || '';

  karate.configure('connectTimeout', 10000);
  karate.configure('readTimeout', 30000);
  karate.configure('headers', { Accept: 'application/json' });

  return {
    baseUrl: baseUrl,
    repoId: repoId,
    mainHead: mainHead,
    uuid: function() { return java.util.UUID.randomUUID() + ''; },
    enc: function(value) { return encodeURIComponent(value); },
    branchUrl: function(branch, suffix) {
      return baseUrl + '/api/repositories/' + encodeURIComponent(repoId) + '/branches/' + encodeURIComponent(branch) + (suffix || '');
    }
  };
}
