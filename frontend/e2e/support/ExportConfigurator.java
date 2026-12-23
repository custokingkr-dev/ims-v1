import java.nio.file.*;
import java.util.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import tools.jackson.databind.json.JsonMapper;
class ExportConfigurator {
 public static void main(String[] args)throws Exception {
  var compiler=new WorkflowConfigurationCompiler();var policy=new WorkflowConfigurationPolicy();var scope=new Scope(WorkflowTemplates.GENERAL_ITEM,"BELTS",null);
  var document=compiler.seed(scope);var compiled=compiler.compile(scope,document);
  var palette=new Palette(scope,document.stages(),policy.required(scope,Protection.FULL,document.stages()).stream().map(code->"sys:"+code).toList(),List.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN"),30,50,100);
  Files.writeString(Path.of(args[0]),JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("scope",scope,"compiled",compiled,"palette",palette)));
 }
}
