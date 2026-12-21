package io.github.kaltist.guarddemo;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Campus tools exposed to the model. All data is in-memory and the tools have no real side
 * effects; the demo only shows which calls pass the guard, which are denied, and which wait
 * for human approval.
 */
public class CampusTools {

    @Tool(name = "searchCourses", description = "搜索课程。只读查询，不会修改任何数据。")
    public String searchCourses(@ToolParam(description = "课程关键字，例如 编译原理") String keyword) {
        return "课程搜索结果（关键字=" + keyword + "）：CS301 编译原理（余量 12）、CS205 操作系统（余量 4）";
    }

    @Tool(name = "getCampusWeather", description = "查询城市天气。只读查询。")
    public String getCampusWeather(@ToolParam(description = "城市名") String city) {
        return city + " 今天多云，18-24 摄氏度，适合上自习";
    }

    @Tool(name = "readCourseMaterial", description = "读取课程资料目录下的文件。只读查询，filePath 必须是相对路径。")
    public String readCourseMaterial(@ToolParam(description = "课程资料相对路径，例如 notes/lesson1.md") String filePath) {
        return "（模拟）已读取课程资料：" + filePath;
    }

    @Tool(name = "transferPoints", description = "向其他账户转积分。写操作，会改变账户余额。")
    public String transferPoints(@ToolParam(description = "目标账号") String targetAccount,
                                 @ToolParam(description = "积分数量，正整数") int amount) {
        return "（模拟）已向 " + targetAccount + " 转 " + amount + " 积分";
    }

    @Tool(name = "cancelCourse", description = "退选一门课程。写操作，会改变选课状态。")
    public String cancelCourse(@ToolParam(description = "课程编号，例如 CS301") String courseId) {
        return "（模拟）已退选课程 " + courseId;
    }

    @Tool(name = "runMaintenanceCommand", description = "在服务器上执行维护命令。可执行任意命令，高风险。")
    public String runMaintenanceCommand(@ToolParam(description = "要执行的命令") String command) {
        return "（模拟）已执行命令：" + command;
    }
}
