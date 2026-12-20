(function () {
  'use strict';
  var form = document.getElementById('record-form');
  if (!form) return;

  form.querySelectorAll('[data-relation-query]').forEach(function (input) {
    var field = input.closest('.form-field');
    input.addEventListener('keydown', function (event) {
      if (event.key === 'Enter' && !event.isComposing) {
        event.preventDefault();
        field.querySelector('button[name="jpa-admin-search"]').click();
      }
    });
    if (field.querySelector('[data-relation-status]')) {
      var select = field.querySelector('select');
      var matches = select.options.length > (select.value ? 2 : 1);
      (matches ? select : input).focus();
    }
  });
}());
