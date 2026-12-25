import fs from 'node:fs';
import path from 'node:path';

/**
 * 任务记录与产物存储：每个任务一个 JSON 文件（data/tasks/<id>.json），
 * 大结果写 data/artifacts/<id>.jsonl；按 TTL 清理，重启后可查询历史任务。
 */
export class TaskStore {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.tasksDir = path.join(dataDir, 'tasks');
    this.artifactsDir = path.join(dataDir, 'artifacts');
    this.workDir = path.join(dataDir, 'work');
    fs.mkdirSync(this.tasksDir, { recursive: true });
    fs.mkdirSync(this.artifactsDir, { recursive: true });
    fs.mkdirSync(this.workDir, { recursive: true });
  }

  taskPath(taskId) {
    return path.join(this.tasksDir, `${taskId}.json`);
  }

  artifactPath(taskId) {
    return path.join(this.artifactsDir, `${taskId}.jsonl`);
  }

  save(task) {
    const file = this.taskPath(task.taskId);
    const tmp = `${file}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(task), 'utf8');
    fs.renameSync(tmp, file);
  }

  get(taskId) {
    try {
      return JSON.parse(fs.readFileSync(this.taskPath(taskId), 'utf8'));
    } catch {
      return null;
    }
  }

  list(limit = 20) {
    let names = [];
    try {
      names = fs.readdirSync(this.tasksDir).filter((n) => n.endsWith('.json'));
    } catch {
      return [];
    }
    const items = [];
    for (const name of names) {
      try {
        const stat = fs.statSync(path.join(this.tasksDir, name));
        items.push({ name, mtime: stat.mtimeMs });
      } catch {
        // ignore
      }
    }
    items.sort((a, b) => b.mtime - a.mtime);
    return items.slice(0, limit).map((it) => {
      try {
        return JSON.parse(fs.readFileSync(path.join(this.tasksDir, it.name), 'utf8'));
      } catch {
        return null;
      }
    }).filter(Boolean);
  }

  createTaskDir(taskId) {
    const dir = path.join(this.workDir, taskId);
    fs.rmSync(dir, { recursive: true, force: true });
    fs.mkdirSync(dir, { recursive: true });
    return dir;
  }

  removeTaskDir(taskId) {
    try {
      fs.rmSync(path.join(this.workDir, taskId), { recursive: true, force: true });
    } catch {
      // ignore
    }
  }

  cleanup({ taskTtlHours, artifactTtlHours }) {
    const now = Date.now();
    const taskCutoff = now - taskTtlHours * 3600 * 1000;
    const artifactCutoff = now - artifactTtlHours * 3600 * 1000;
    let removedTasks = 0;
    let removedArtifacts = 0;
    try {
      for (const name of fs.readdirSync(this.tasksDir)) {
        const file = path.join(this.tasksDir, name);
        try {
          if (fs.statSync(file).mtimeMs < taskCutoff) {
            fs.rmSync(file, { force: true });
            removedTasks += 1;
          }
        } catch {
          // ignore
        }
      }
    } catch {
      // ignore
    }
    try {
      for (const name of fs.readdirSync(this.artifactsDir)) {
        const file = path.join(this.artifactsDir, name);
        try {
          if (fs.statSync(file).mtimeMs < artifactCutoff) {
            fs.rmSync(file, { force: true });
            removedArtifacts += 1;
          }
        } catch {
          // ignore
        }
      }
    } catch {
      // ignore
    }
    // 工作目录仅在任务结束后由 runner 清理，这里兜底清理超过 24h 的遗留目录
    try {
      for (const name of fs.readdirSync(this.workDir)) {
        const dir = path.join(this.workDir, name);
        try {
          if (fs.statSync(dir).mtimeMs < now - 24 * 3600 * 1000) {
            fs.rmSync(dir, { recursive: true, force: true });
          }
        } catch {
          // ignore
        }
      }
    } catch {
      // ignore
    }
    return { removedTasks, removedArtifacts };
  }
}
