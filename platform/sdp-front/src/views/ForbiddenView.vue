<template>
  <el-result icon="warning" title="403 无权限" sub-title="当前账号无权访问该页面；如需开通请联系系统管理员。">
    <template #extra>
      <el-button type="primary" @click="$router.replace('/dashboard')">返回工作台</el-button>
    </template>
  </el-result>
</template>

<script setup lang="ts"></script>
