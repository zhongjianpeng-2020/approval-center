/* 审批中心 · 登录页 #/login */
window.APP = window.APP || {};
(function (A) {
  'use strict';

  window.Vue.component('login-page', {
    data: function () {
      return {
        form: { username: '', password: '' },
        rules: {
          username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
          password: [{ required: true, message: '请输入口令', trigger: 'blur' }]
        },
        loading: false,
        errorMsg: ''
      };
    },
    methods: {
      submit: function () {
        var self = this;
        if (this.loading) { return; }
        this.$refs.loginForm.validate(function (valid) {
          if (!valid) { return; }
          self.doLogin();
        });
      },
      doLogin: function () {
        var self = this;
        this.loading = true;
        this.errorMsg = '';
        A.api.login(this.form.username.trim(), this.form.password)
          .then(function (data) {
            A.setAuth(data);
            return A.api.userinfo().then(function (info) {
              A.setUserInfo(info);
            }).catch(function () {
              /* 权限信息失败不阻断登录：auth.ready 保持 false，布局按 fail-closed 隐藏权限菜单并给出提示 */
              A.toastError('登录成功，但用户权限信息加载失败，管理菜单已隐藏；请刷新页面重试');
            });
          })
          .then(function () {
            A.go('/todo', true);
          })
          .catch(function (err) {
            self.errorMsg = (err && err.message) ? err.message : '登录失败，请稍后重试';
          })
          .then(function () {
            self.loading = false;
          });
      }
    },
    template: [
      '<div class="login-page">',
      '  <div class="login-card">',
      '    <div class="login-brand"><i class="el-icon-s-check"></i></div>',
      '    <h1 class="login-title">审批中心</h1>',
      '    <p class="login-sub">Approval Center</p>',
      '    <el-form ref="loginForm" :model="form" :rules="rules" @submit.native.prevent>',
      '      <el-form-item prop="username">',
      '        <el-input v-model="form.username" placeholder="请输入账号" prefix-icon="el-icon-user" size="large" clearable @keyup.enter.native="submit"></el-input>',
      '      </el-form-item>',
      '      <el-form-item prop="password">',
      '        <el-input v-model="form.password" type="password" show-password placeholder="请输入口令" prefix-icon="el-icon-lock" size="large" @keyup.enter.native="submit"></el-input>',
      '      </el-form-item>',
      '      <el-alert v-if="errorMsg" :title="errorMsg" type="error" :closable="false" show-icon class="login-error"></el-alert>',
      '      <el-button type="primary" size="large" class="login-button" :loading="loading" @click="submit">{{ loading ? \'登录中…\' : \'登 录\' }}</el-button>',
      '    </el-form>',
      '    <p class="login-tip">演示账号：admin / Admin@123</p>',
      '  </div>',
      '</div>'
    ].join('\n')
  });
})(window.APP);
