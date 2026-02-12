- Use this file to provide workspace-specific custom instructions to Copilot.
- [x] Verify that the copilot-instructions.md file in the .github directory is created.
- [x] Clarify Project Requirements
  Ask for project type, language, and frameworks if they are not specified. Skip when already provided.
- [x] Scaffold the Project
  Ensure the previous step is complete, run scaffolding in the current directory, and fall back to manual creation when tooling is unavailable.
- [x] Customize the Project
  Confirm earlier steps, plan the required changes, and apply them using user guidance.
- [x] Install Required Extensions
  Only install extensions listed by get_project_setup_info; otherwise mark the step complete without installing anything.
- [x] Compile the Project
  Verify prerequisites, install missing dependencies, and run diagnostics or tests to confirm compilation succeeds.
- [x] Create and Run Task
  Create a VS Code task only if the project requires it; otherwise document that no task was needed.
- [x] Launch the Project
  Prompt the user for confirmation before launching or debugging the project.
- [x] Ensure Documentation is Complete
  Confirm README.md is current and remove all HTML comments from this instructions file.

Execution Guidelines
- Work through each checklist item systematically.
- Keep communication concise and focused.
- Follow development best practices.
